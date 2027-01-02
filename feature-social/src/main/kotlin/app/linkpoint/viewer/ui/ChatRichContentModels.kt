package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ResolvedLure
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ExtractedSltTime
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.theme.ResolvedLook
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

private val EXPLICIT_SLURL_REGEX = Regex(
    """(?:secondlife://|sl://|hop://|https?://(?:maps\.secondlife\.com|(?:www\.)?slurl\.com)/secondlife/)[^\s<>"'\]]+""",
    RegexOption.IGNORE_CASE,
)

private const val TRAILING_URL_PUNCTUATION = ".,;:!?)>}]\"'"

/**
 * Extracts explicit Second Life / OpenSim SLurls from chat text using [SlurlParser.parseUrl],
 * deduplicating repeated links within the same message.
 */
fun extractSlurlDestinations(text: String): List<SlurlDestination> {
    if (text.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>()
    val results = mutableListOf<SlurlDestination>()
    for (match in EXPLICIT_SLURL_REGEX.findAll(text)) {
        val candidate = match.value.trimEnd { it in TRAILING_URL_PUNCTUATION }
        val parsed = SlurlParser.parseUrl(candidate) ?: continue
        val key = "${parsed.region.lowercase()}/${parsed.x}/${parsed.y}/${parsed.z}/${parsed.gridHost.orEmpty().lowercase()}"
        if (seen.add(key)) {
            results += parsed
        }
    }
    return results
}

/**
 * Extracts explicit timezone-tagged time expressions (`SLT`, `PST`, `PDT`, `UTC`, `GMT`)
 * in both 12-hour and 24-hour formats from chat or notice text for inline local-time conversion.
 */
fun extractSltTimeConversions(
    text: String,
    clock: Clock = Clock.systemUTC(),
    localZone: ZoneId = ZoneId.systemDefault(),
): List<ExtractedSltTime> = SecondLifeTime.extractTimeExpressions(
    text = text,
    clock = clock,
    localZone = localZone,
)

private fun lureMatchesPeer(
    lure: PendingOffer.Lure,
    peerId: UUID,
    peerName: String,
): Boolean {
    val agentId = lure.fromAgentId?.takeUnless { it == Messages.NULL_UUID }
    return when {
        agentId != null -> agentId == peerId
        peerName.isNotBlank() -> lure.fromName.equals(peerName, ignoreCase = true)
        else -> false
    }
}

/**
 * Returns pending [PendingOffer.Lure] entries from [offers] belonging to the IM peer identified
 * by [peerId] (or matching [peerName] when the lure did not carry a sender UUID).
 */
fun matchLuresForPeer(
    offers: List<PendingOffer>,
    peerId: UUID,
    peerName: String,
): List<PendingOffer.Lure> = offers.filterIsInstance<PendingOffer.Lure>().filter { lure ->
    lureMatchesPeer(lure, peerId, peerName)
}

data class TranscriptLureItem(
    val lure: PendingOffer.Lure,
    val status: LureResponseStatus = LureResponseStatus.PENDING,
) {
    val id: UUID get() = lure.id
}

/**
 * Merges session-resolved lures and active pending lures for the open IM peer so accepted and
 * declined lures remain visible in the transcript above any pending lures awaiting response.
 */
fun matchTranscriptLuresForPeer(
    offers: List<PendingOffer>,
    resolvedLures: List<ResolvedLure>,
    peerId: UUID,
    peerName: String,
): List<TranscriptLureItem> {
    val pending = matchLuresForPeer(offers, peerId, peerName)
    val pendingIds = pending.mapTo(HashSet(pending.size)) { it.id }
    val resolved = resolvedLures
        .filter { it.id !in pendingIds && lureMatchesPeer(it.lure, peerId, peerName) }
        .map { TranscriptLureItem(lure = it.lure, status = it.status) }
    return resolved + pending.map { TranscriptLureItem(lure = it, status = LureResponseStatus.PENDING) }
}

data class ImThreadSummary(
    val peerId: UUID,
    val peerName: String,
    val preview: String,
    val lastTimestampMs: Long,
    val hasPendingLure: Boolean = false,
)

/**
 * Builds the ordered list of IM threads for the horizontal chip switcher and inbox list,
 * merging message transcripts, any currently open peer, and pending teleport lure senders,
 * while filtering out session-dismissed threads whose latest message is at or before their
 * dismissal timestamp (unless they have a pending lure or are currently open).
 */
fun buildImThreadSummaries(
    ims: List<ChatEntry>,
    offers: List<PendingOffer>,
    openPeerId: UUID?,
    openPeerName: String,
    selfId: UUID?,
    dismissedAtMs: Map<UUID, Long> = emptyMap(),
    residentFallback: String = "Resident",
    teleportOfferFallback: String = "Teleport offer",
): List<ImThreadSummary> {
    val byPeer = LinkedHashMap<UUID, ImThreadSummary>()
    val grouped = ims.groupBy { it.sessionId }.values
        .mapNotNull { thread ->
            val last = thread.maxByOrNull { it.timestampMs } ?: return@mapNotNull null
            val peerEntry = thread.lastOrNull { !it.outgoing && it.fromId != null && it.fromId != selfId }
                ?: thread.lastOrNull { it.fromId != null && it.fromId != selfId }
                ?: last
            val peerId = peerEntry.fromId?.takeUnless { it == Messages.NULL_UUID } ?: return@mapNotNull null
            val peerName = thread.lastOrNull { !it.outgoing }?.fromName?.takeIf { it.isNotBlank() }
                ?: thread.lastOrNull { !it.peerName.isNullOrBlank() }?.peerName
                ?: peerEntry.fromName.ifBlank { residentFallback }
            ImThreadSummary(
                peerId = peerId,
                peerName = peerName,
                preview = last.text,
                lastTimestampMs = last.timestampMs,
            )
        }
        .sortedByDescending { it.lastTimestampMs }

    for (item in grouped) {
        byPeer[item.peerId] = item
    }

    for (lure in offers.filterIsInstance<PendingOffer.Lure>()) {
        val lurePeer = lure.fromAgentId?.takeUnless { it == Messages.NULL_UUID } ?: continue
        val existing = byPeer[lurePeer]
        if (existing != null) {
            byPeer[lurePeer] = existing.copy(hasPendingLure = true)
        } else {
            byPeer[lurePeer] = ImThreadSummary(
                peerId = lurePeer,
                peerName = lure.fromName.ifBlank { residentFallback },
                preview = lure.text.ifBlank { teleportOfferFallback },
                lastTimestampMs = Long.MAX_VALUE - 1L,
                hasPendingLure = true,
            )
        }
    }

    if (openPeerId != null && !byPeer.containsKey(openPeerId)) {
        byPeer[openPeerId] = ImThreadSummary(
            peerId = openPeerId,
            peerName = openPeerName.ifBlank { residentFallback },
            preview = "",
            lastTimestampMs = Long.MAX_VALUE,
        )
    }

    return byPeer.values
        .filter { summary ->
            val dismissedAt = dismissedAtMs[summary.peerId] ?: return@filter true
            summary.peerId == openPeerId ||
                summary.hasPendingLure ||
                summary.lastTimestampMs > dismissedAt
        }
        .sortedByDescending { it.lastTimestampMs }
}

/**
 * Returns the 0-based index of the last historical entry in a chronologically ordered transcript
 * so the `Previous session` divider renders immediately after restored messages and before any
 * live session lines (or `null` when the transcript contains no historical entries).
 */
fun findHistoryDividerIndex(isHistoricalFlags: List<Boolean>): Int? {
    val lastHistorical = isHistoricalFlags.indexOfLast { it }
    return if (lastHistorical >= 0) lastHistorical else null
}

data class ChatMessageActionTarget(
    val messageId: Long = 0L,
    val senderId: UUID?,
    val senderName: String,
    val bodyText: String,
    val isOutgoing: Boolean,
    val isObject: Boolean,
    val canBlock: Boolean,
    val isMuted: Boolean,
    val canSendIm: Boolean = false,
    val canFocusCamera: Boolean = false,
    val canQuoteReply: Boolean = false,
    val canMentionSender: Boolean = false,
    val namesHidden: Boolean = false,
    val canTranslate: Boolean = true,
    val isTranslated: Boolean = false,
    val showingOriginal: Boolean = false,
    val timestampMs: Long = 0L,
    val channelLabel: String? = null,
    val isBookmarked: Boolean = false,
)

fun isLandmarkDestinationSaved(
    destination: SlurlDestination,
    savedLocations: List<TeleportHistoryEntry>,
): Boolean {
    val targetRegion = destination.region.trim()
    if (targetRegion.isEmpty()) return false
    return savedLocations.any { entry ->
        entry.regionName.trim().equals(targetRegion, ignoreCase = true) &&
            kotlin.math.round(entry.x).toInt() == destination.x &&
            kotlin.math.round(entry.y).toInt() == destination.y &&
            kotlin.math.round(entry.z).toInt() == destination.z
    }
}

fun indexMapBlocksByRegionName(
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): Map<String, MapBlockInfo> {
    if (mapBlocks.isEmpty()) return emptyMap()
    val indexed = LinkedHashMap<String, MapBlockInfo>(mapBlocks.size)
    for (block in mapBlocks.values) {
        val normalized = block.name.trim().lowercase(Locale.getDefault())
        if (normalized.isEmpty()) continue
        val existing = indexed[normalized]
        if (existing == null || (!MapTiles.isBlockOnline(existing) && MapTiles.isBlockOnline(block))) {
            indexed[normalized] = block
        }
    }
    return indexed
}

fun findLandmarkMapBlock(
    destination: SlurlDestination,
    mapBlocksByName: Map<String, MapBlockInfo>,
): MapBlockInfo? {
    val normalized = destination.region.trim().lowercase(Locale.getDefault())
    if (normalized.isEmpty()) return null
    return mapBlocksByName[normalized]
}

fun landmarkMaturityRatingKind(regionBlock: MapBlockInfo?): RegionRatingKind? {
    val kind = MapTiles.ratingKind(regionBlock?.access)
    return when (kind) {
        RegionRatingKind.GENERAL,
        RegionRatingKind.MODERATE,
        RegionRatingKind.ADULT,
        -> kind

        RegionRatingKind.OFFLINE,
        RegionRatingKind.WATER,
        RegionRatingKind.UNKNOWN,
        -> null
    }
}

data class ImComposeResidentShapeTokens(
    val avatarShape: Shape,
    val statusDotShape: Shape,
)

fun resolveImComposeResidentShapeTokens(look: ResolvedLook): ImComposeResidentShapeTokens = ImComposeResidentShapeTokens(
    avatarShape = look.badgeShape,
    statusDotShape = look.statusDotShape,
)
