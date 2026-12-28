package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CommentsDisabled
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ResolvedLure
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.scaledAvatarSize
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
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
internal fun extractSlurlDestinations(text: String): List<SlurlDestination> {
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
internal fun matchLuresForPeer(
    offers: List<PendingOffer>,
    peerId: UUID,
    peerName: String,
): List<PendingOffer.Lure> = offers.filterIsInstance<PendingOffer.Lure>().filter { lure ->
    lureMatchesPeer(lure, peerId, peerName)
}

internal data class TranscriptLureItem(
    val lure: PendingOffer.Lure,
    val status: LureResponseStatus = LureResponseStatus.PENDING,
) {
    val id: UUID get() = lure.id
}

/**
 * Merges session-resolved lures and active pending lures for the open IM peer so accepted and
 * declined lures remain visible in the transcript above any pending lures awaiting response.
 */
internal fun matchTranscriptLuresForPeer(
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

internal data class ImThreadSummary(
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
internal fun buildImThreadSummaries(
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
internal fun findHistoryDividerIndex(isHistoricalFlags: List<Boolean>): Int? {
    val lastHistorical = isHistoricalFlags.indexOfLast { it }
    return if (lastHistorical >= 0) lastHistorical else null
}

internal enum class GroupRosterFilter {
    ALL,
    MODERATORS,
    MUTED,
}

internal data class GroupRosterParticipant(
    val id: UUID,
    val name: String,
    val isOnline: Boolean,
    val isNearby: Boolean,
    val isFriend: Boolean,
    val isSavedContact: Boolean,
    val isBlocked: Boolean,
    val isSelf: Boolean,
    val messageCount: Int,
    val isModerator: Boolean = false,
    val isTextMuted: Boolean = false,
    val isVoiceMuted: Boolean = false,
    val isLiveSessionMember: Boolean = false,
    val roleTitle: String? = null,
    val isOwner: Boolean = false,
    val isVoiceSpeaking: Boolean = false,
)

/**
 * Derives the active Group Participant Roster by merging live simulator session participants
 * (`ChatterBoxSessionAgentListUpdates`) with recent group speakers, enriched with friends,
 * nearby radar avatars, saved contacts, resolved names, personal mute list, group member
 * role/owner metadata, and active voice channel speaking state.
 */
internal fun buildGroupRosterParticipants(
    lines: List<GroupChatEntry>,
    friends: List<Friend>,
    nearby: List<NearbyAvatar>,
    contacts: List<Contact>,
    mutedIds: Set<UUID>,
    selfId: UUID?,
    liveParticipants: Map<UUID, GroupSessionParticipant> = emptyMap(),
    knownNames: Map<UUID, String> = emptyMap(),
    locale: Locale = Locale.getDefault(),
    context: android.content.Context? = null,
    groupMembers: List<GroupMember> = emptyList(),
    voiceParticipants: Map<UUID, VoiceParticipant> = emptyMap(),
    residentFallback: String = "Resident",
): List<GroupRosterParticipant> {
    val friendById = friends.associateBy { it.id }
    val nearbyById = nearby.associateBy { it.id }
    val memberById = groupMembers.associateBy { it.agentId }
    val contactIds = contacts.mapTo(HashSet()) { it.id }
    val counts = LinkedHashMap<UUID, Int>()
    val names = LinkedHashMap<UUID, String>()

    for (entry in lines) {
        val speakerId = entry.fromId?.takeUnless { it == Messages.NULL_UUID } ?: continue
        counts[speakerId] = (counts[speakerId] ?: 0) + 1
        val trimmed = entry.fromName.trim()
        if (trimmed.isNotEmpty() && trimmed != "—" && !names.containsKey(speakerId)) {
            names[speakerId] = trimmed
        }
    }

    val allIds = LinkedHashSet<UUID>(liveParticipants.size + counts.size)
    for (id in liveParticipants.keys) {
        if (id != Messages.NULL_UUID) {
            val _ = allIds.add(id)
        }
    }
    for (id in counts.keys) {
        val _ = allIds.add(id)
    }

    return allIds.map { id ->
        val live = liveParticipants[id]
        val isLive = live != null
        val friend = friendById[id]
        val nearbyAvatar = nearbyById[id]
        val member = memberById[id]
        val isNearby = nearbyAvatar != null
        val resolvedName = live?.name?.takeIf { it.isNotBlank() && it != "—" }
            ?: names[id]
            ?: knownNames[id]?.takeIf { it.isNotBlank() && it != "—" }
            ?: friend?.name?.takeIf { it.isNotBlank() }
            ?: nearbyAvatar?.name?.takeIf { it.isNotBlank() }
            ?: context?.getString(app.linkpoint.viewer.R.string.social_people_resident_fallback)
            ?: residentFallback
        GroupRosterParticipant(
            id = id,
            name = resolvedName,
            isOnline = isLive || friend?.online == true || isNearby || id == selfId,
            isNearby = isNearby,
            isFriend = friend != null,
            isSavedContact = id.toString() in contactIds,
            isBlocked = id in mutedIds,
            isSelf = id == selfId,
            messageCount = counts[id] ?: 0,
            isModerator = live?.isModerator == true,
            isTextMuted = live?.isTextMuted == true,
            isVoiceMuted = live?.isVoiceMuted == true,
            isLiveSessionMember = isLive,
            roleTitle = member?.title?.trim()?.takeIf { it.isNotEmpty() && it != "—" },
            isOwner = member?.isOwner == true,
            isVoiceSpeaking = voiceParticipants[id]?.speaking == true,
        )
    }.sortedWith(
        compareByDescending<GroupRosterParticipant> { it.isModerator }
            .thenByDescending { it.isOnline }
            .thenByDescending { it.isNearby }
            .thenBy(LocaleFormatters.stringComparator(locale = locale)) { it.name }
            .thenBy { it.id },
    )
}

internal data class ChatMessageActionTarget(
    val messageId: Long = 0L,
    val senderId: UUID?,
    val senderName: String,
    val bodyText: String,
    val isOutgoing: Boolean,
    val isObject: Boolean,
    val canBlock: Boolean,
    val isMuted: Boolean,
    val canSendIm: Boolean = false,
    val canTranslate: Boolean = true,
    val isTranslated: Boolean = false,
    val showingOriginal: Boolean = false,
)

internal fun isLandmarkDestinationSaved(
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

internal fun indexMapBlocksByRegionName(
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

internal fun findLandmarkMapBlock(
    destination: SlurlDestination,
    mapBlocksByName: Map<String, MapBlockInfo>,
): MapBlockInfo? {
    val normalized = destination.region.trim().lowercase(Locale.getDefault())
    if (normalized.isEmpty()) return null
    return mapBlocksByName[normalized]
}

internal fun landmarkMaturityRatingKind(regionBlock: MapBlockInfo?): RegionRatingKind? {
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

@Composable
private fun LandmarkMapFallbackPanel(
    maturityLabel: String?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hatchColor = cs.outlineVariant.copy(alpha = 0.22f)
    Column(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(cs.surfaceContainerLow)
            .drawBehind {
                val step = 7.dp.toPx()
                val stroke = 1.dp.toPx()
                var offset = -size.height
                while (offset < size.width + size.height) {
                    drawLine(
                        color = hatchColor,
                        start = Offset(offset, size.height),
                        end = Offset(offset + size.height, 0f),
                        strokeWidth = stroke,
                    )
                    offset += step
                }
            }
            .padding(horizontal = 6.dp, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("landmark_card_fallback_panel"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = LinkpointIcons.World.LocationPlace,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(22.dp),
        )
        if (maturityLabel != null) {
            Text(
                text = maturityLabel.uppercase(Locale.getDefault()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("landmark_card_fallback_rating"),
            )
        }
    }
}

@Composable
internal fun LandmarkCard(
    destination: SlurlDestination,
    onTeleport: () -> Unit,
    onViewOnMap: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    isSaved: Boolean = false,
    regionBlock: MapBlockInfo? = null,
    mapServerUrl: String? = null,
    mapTileLoader: MapTileLoader? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val maturityKind = remember(regionBlock) { landmarkMaturityRatingKind(regionBlock) }
    val maturityLabel = maturityKind?.let { localizedRegionRatingLabel(it) }
    val tileUrl = remember(regionBlock?.x, regionBlock?.y, mapServerUrl) {
        regionBlock?.let { MapTiles.tileUrl(it.x, it.y, mapServerUrl) }
    }
    val liveAvatarCount = remember(regionBlock) {
        if (regionBlock != null && MapTiles.isBlockOnline(regionBlock)) {
            regionBlock.agents.coerceAtLeast(0)
        } else {
            null
        }
    }
    val coordinatesText = "${destination.x}, ${destination.y}, ${destination.z}"
    val avatarsLabel = liveAvatarCount?.let { count ->
        pluralStringResource(R.plurals.social_chat_landmark_avatars, count, count)
    }

    val fontScale = currentEffectiveFontScale()
    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_landmark_card"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: full-bleed left map preview panel with padded right column
    ) {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                Box(
                    modifier = Modifier.testTag("landmark_card_preview_panel"),
                ) {
                    if (tileUrl != null && mapTileLoader != null) {
                        MapTileImage(
                            tileUrl = tileUrl,
                            mapTileLoader = mapTileLoader,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("landmark_card_map_tile"),
                            fallback = {
                                LandmarkMapFallbackPanel(maturityLabel = maturityLabel)
                            },
                        )
                    } else {
                        LandmarkMapFallbackPanel(maturityLabel = maturityLabel)
                    }
                }
                Box(
                    modifier = Modifier.background(cs.outlineVariant),
                )
                Column(
                    modifier = Modifier.padding(look.densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = destination.region,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (maturityLabel != null) {
                                Text(
                                    text = maturityLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(cs.surfaceContainerLow)
                                        .themedBorder(width = 1.dp, color = cs.outlineVariant, shape = MaterialTheme.shapes.extraSmall)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("landmark_card_maturity_badge"),
                                )
                            }
                        }
                        Text(
                            text = buildAnnotatedString {
                                append(coordinatesText)
                                if (avatarsLabel != null) {
                                    append(" · ")
                                    withStyle(
                                        SpanStyle(
                                            color = cs.primary,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                    ) {
                                        append(avatarsLabel)
                                    }
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("landmark_card_metadata"),
                        )
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = onTeleport,
                            enabled = isConnected,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_teleport"),
                        ) {
                            Text(text = stringResource(R.string.social_info_teleport))
                        }
                        ThemedButton(
                            onClick = onViewOnMap,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_view_map"),
                        ) {
                            Text(text = stringResource(R.string.social_chat_landmark_view_map))
                        }
                        ThemedButton(
                            onClick = onSave,
                            variant = ThemedButtonVariant.OUTLINED,
                            enabled = !isSaved,
                            colors = if (isSaved) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                                    contentColor = cs.primary,
                                    disabledContainerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                                    disabledContentColor = cs.primary,
                                )
                            } else {
                                null
                            },
                            border = if (isSaved) look.borderStroke(color = cs.primary, width = 1.dp, enforceContrast = false) else null,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_save"),
                        ) {
                            if (isSaved) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Text(
                                text = stringResource(
                                    if (isSaved) R.string.social_chat_landmark_saved else R.string.social_chat_landmark_save,
                                ),
                            )
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            measureAdaptivePreviewCard(
                measurables = measurables,
                constraints = constraints,
                fontScale = fontScale,
            )
        }
    }
}

@Composable
internal fun LureCard(
    lure: PendingOffer.Lure,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    status: LureResponseStatus = LureResponseStatus.PENDING,
) {
    val cs = MaterialTheme.colorScheme
    val residentFallback = stringResource(R.string.notif_fallback_resident)
    val embeddedDest = remember(lure.text) { extractSlurlDestinations(lure.text).firstOrNull() }
    val subtitle = embeddedDest?.toDisplayLabel()
        ?: stringResource(R.string.social_chat_lure_from, lure.fromName.ifBlank { residentFallback })
    val accentBarColor = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.outlineVariant
    }
    val iconContainerColor = when (status) {
        LureResponseStatus.PENDING -> cs.secondary.copy(alpha = 0.16f)
        LureResponseStatus.ACCEPTED -> cs.primary.copy(alpha = 0.16f)
        LureResponseStatus.DECLINED -> cs.surfaceContainerHigh
    }
    val iconTint = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.onSurfaceVariant
    }
    val titleColor = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.onSurfaceVariant
    }

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_lure_card_${lure.id}"),
        accentBarColor = accentBarColor,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.social_chat_teleport_offer),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (status) {
                    LureResponseStatus.ACCEPTED -> {
                        ThemedStatusBadge(
                            label = stringResource(R.string.social_chat_lure_status_accepted),
                            icon = LinkpointIcons.Status.Confirm,
                            tone = StatusBadgeTone.PRIMARY,
                            modifier = Modifier.testTag("lure_card_status_${lure.id}"),
                        )
                    }

                    LureResponseStatus.DECLINED -> {
                        ThemedStatusBadge(
                            label = stringResource(R.string.social_chat_lure_status_declined),
                            icon = LinkpointIcons.Action.Close,
                            tone = StatusBadgeTone.NEUTRAL,
                            modifier = Modifier.testTag("lure_card_status_${lure.id}"),
                        )
                    }

                    LureResponseStatus.PENDING -> Unit
                }
            }
            if (lure.text.isNotBlank()) {
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "\"${lure.text.trim()}\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
            }
            if (status == LureResponseStatus.PENDING) {
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = onAccept,
                        enabled = isConnected,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lure_card_accept_${lure.id}"),
                    ) {
                        Text(stringResource(R.string.social_chat_accept))
                    }
                    ThemedButton(
                        onClick = onDecline,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = isConnected,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lure_card_decline_${lure.id}"),
                    ) {
                        Text(stringResource(R.string.social_chat_decline))
                    }
                }
                if (!isConnected) {
                    Text(
                        text = stringResource(R.string.social_chat_lure_offline_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lure_card_offline_hint_${lure.id}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatMessageActionSheet(
    target: ChatMessageActionTarget,
    onDismiss: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onCopyMessage: (String) -> Unit,
    onToggleBlock: (UUID, String, Boolean, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onSendIm: ((UUID, String) -> Unit)? = null,
    onTranslateMessage: ((ChatMessageActionTarget) -> Unit)? = null,
    onToggleOriginal: ((Long) -> Unit)? = null,
    onOpenLink: ((String) -> Unit)? = null,
    onCopyLink: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val residentFallback = stringResource(R.string.notif_fallback_resident)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val detectedLinks = remember(target.bodyText) { SlurlParser.extractInlineLinks(target.bodyText) }
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = target.senderName.ifBlank { residentFallback },
        subtitle = stringResource(R.string.social_chat_message_actions),
        onClose = onDismiss,
        scrollableBody = true,
        modifier = modifier.testTag("chat_message_action_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        if (target.senderId != null) {
            ThemedButton(
                onClick = {
                    onOpenProfile(target.senderId, target.senderName.ifBlank { residentFallback })
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_profile"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Avatar.Profile, contentDescription = null, tint = cs.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.social_chat_open_profile),
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurface,
                    )
                }
            }
        }
        if (onSendIm != null && target.canSendIm && target.senderId != null) {
            ThemedButton(
                onClick = {
                    onSendIm(target.senderId, target.senderName.ifBlank { residentFallback })
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_send_im"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, tint = cs.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.social_chat_send_im),
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurface,
                    )
                }
            }
        }
        ThemedButton(
            onClick = {
                onCopyMessage(target.bodyText)
                onDismiss()
            },
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("chat_message_action_copy"),
            contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, tint = cs.onSurfaceVariant)
                Text(
                    text = stringResource(R.string.social_chat_copy_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = cs.onSurface,
                )
            }
        }
        detectedLinks.forEachIndexed { idx, link ->
            val shortTarget = link.rawUri
                .removePrefix("https://")
                .removePrefix("http://")
                .take(28)
            val openLabel = if (detectedLinks.size == 1) {
                stringResource(R.string.chat_link_open_link)
            } else {
                stringResource(R.string.chat_link_open_specific_link, shortTarget)
            }
            val copyLabel = if (detectedLinks.size == 1) {
                stringResource(R.string.chat_link_copy_link)
            } else {
                stringResource(R.string.chat_link_copy_specific_link, shortTarget)
            }
            if (onOpenLink != null) {
                ThemedButton(
                    onClick = {
                        onOpenLink(link.rawUri)
                        onDismiss()
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("chat_message_action_open_link_$idx"),
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, tint = cs.primary)
                        Text(
                            text = openLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            ThemedButton(
                onClick = {
                    (onCopyLink ?: onCopyMessage)(link.rawUri)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_copy_link_$idx"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null, tint = cs.primary)
                    Text(
                        text = copyLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (target.canTranslate && (onTranslateMessage != null || onToggleOriginal != null)) {
            val showingTranslated = target.isTranslated && !target.showingOriginal
            val actionLabel = when {
                showingTranslated -> stringResource(R.string.social_chat_show_original)
                target.isTranslated -> stringResource(R.string.social_chat_show_translation)
                else -> stringResource(R.string.social_chat_translate_action)
            }
            ThemedButton(
                onClick = {
                    if (target.isTranslated && onToggleOriginal != null) {
                        onToggleOriginal(target.messageId)
                    } else {
                        onTranslateMessage?.invoke(target)
                    }
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(
                        if (showingTranslated) {
                            "chat_message_action_show_original"
                        } else {
                            "chat_message_action_translate"
                        },
                    ),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.System.Locale, contentDescription = null, tint = cs.primary)
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurface,
                    )
                }
            }
        }
        if (target.canBlock && target.senderId != null) {
            val actionColor = if (target.isMuted) cs.primary else cs.error
            ThemedButton(
                onClick = {
                    onToggleBlock(target.senderId, target.senderName, target.isObject, target.isMuted)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                colors = ButtonDefaults.textButtonColors(contentColor = actionColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_block"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, tint = actionColor)
                    Text(
                        text = stringResource(
                            if (target.isMuted) R.string.social_chat_unblock_resident else R.string.social_chat_block_resident,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = actionColor,
                    )
                }
            }
        }
    }
}

@Composable
internal fun GroupRosterPanel(
    groupName: String,
    participants: List<GroupRosterParticipant>,
    onClose: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onToggleBlock: (UUID, String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    canModerate: Boolean = false,
    pendingMuteOverrides: Map<UUID, Pair<Boolean, Boolean>> = emptyMap(),
    moderationError: String? = null,
    onDismissError: (() -> Unit)? = null,
    moderationStatus: String? = null,
    onDismissStatus: (() -> Unit)? = null,
    onToggleGroupMute: ((UUID, Boolean, Boolean) -> Unit)? = null,
    canEject: Boolean = false,
    pendingEjectIds: Set<UUID> = emptySet(),
    onRequestEject: ((UUID, String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val okColor = lp.ok
    val warnColor = lp.warn
    var selectedFilter by remember { mutableStateOf(GroupRosterFilter.ALL) }

    val selectedStateDesc = stringResource(R.string.social_chat_group_roster_filter_selected)
    val notSelectedStateDesc = stringResource(R.string.social_chat_group_roster_filter_not_selected)
    val stateMutedLabel = stringResource(R.string.social_chat_group_roster_state_muted)
    val stateUnmutedLabel = stringResource(R.string.social_chat_group_roster_state_unmuted)
    val stateUpdatingLabel = stringResource(R.string.social_chat_group_roster_state_updating)
    val statusModerator = stringResource(R.string.social_chat_group_roster_status_moderator)
    val statusTextMuted = stringResource(R.string.social_chat_group_roster_status_text_muted)
    val statusVoiceMuted = stringResource(R.string.social_chat_group_roster_status_voice_muted)
    val statusYou = stringResource(R.string.social_chat_group_roster_status_you)
    val statusSilent = stringResource(R.string.social_chat_group_roster_status_silent)
    val statusNearby = stringResource(R.string.social_chat_group_roster_status_nearby)
    val statusOnline = stringResource(R.string.social_chat_group_roster_status_online)
    val statusFriend = stringResource(R.string.social_chat_group_roster_status_friend)
    val statusContact = stringResource(R.string.social_chat_group_roster_status_contact)
    val statusBlockedPersonally = stringResource(R.string.social_chat_group_roster_status_blocked_personally)
    val statusActive = stringResource(R.string.social_chat_group_roster_status_active)
    val openProfileLabel = stringResource(R.string.social_chat_open_profile)
    val blockPersonallyLabel = stringResource(R.string.social_chat_group_roster_block_personally)
    val unblockPersonallyLabel = stringResource(R.string.social_chat_group_roster_unblock_personally)
    val ejectMemberLabel = stringResource(R.string.group_eject_confirm_action)
    val ownerBadgeLabel = stringResource(R.string.group_member_owner_badge)
    val speakingBadgeLabel = stringResource(R.string.social_voice_badge_speaking)

    val filteredParticipants = remember(participants, selectedFilter, pendingMuteOverrides) {
        when (selectedFilter) {
            GroupRosterFilter.ALL -> participants

            GroupRosterFilter.MODERATORS -> participants.filter { it.isModerator }

            GroupRosterFilter.MUTED -> participants.filter { p ->
                val pending = pendingMuteOverrides[p.id]
                val effectiveTextMuted = pending?.first ?: p.isTextMuted
                val effectiveVoiceMuted = pending?.second ?: p.isVoiceMuted
                effectiveTextMuted || effectiveVoiceMuted
            }
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.social_chat_group_roster),
        subtitle = pluralStringResource(R.plurals.social_chat_group_roster_subtitle, participants.size, groupName, participants.size),
        onClose = onClose,
        weightBody = true,
        modifier = modifier
            .fillMaxWidth()
            .testTag("group_roster_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                val allSelected = selectedFilter == GroupRosterFilter.ALL
                ThemedChip(
                    selected = allSelected,
                    onClick = { selectedFilter = GroupRosterFilter.ALL },
                    label = { Text(stringResource(R.string.social_chat_group_roster_filter_all)) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (allSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_all"),
                )
                val moderatorsSelected = selectedFilter == GroupRosterFilter.MODERATORS
                ThemedChip(
                    selected = moderatorsSelected,
                    onClick = { selectedFilter = GroupRosterFilter.MODERATORS },
                    label = { Text(stringResource(R.string.social_chat_group_roster_filter_moderators)) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (moderatorsSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_moderators"),
                )
                val mutedSelected = selectedFilter == GroupRosterFilter.MUTED
                ThemedChip(
                    selected = mutedSelected,
                    onClick = { selectedFilter = GroupRosterFilter.MUTED },
                    label = { Text(stringResource(R.string.social_chat_group_roster_filter_muted)) },
                    modifier = Modifier
                        .semantics {
                            stateDescription = if (mutedSelected) selectedStateDesc else notSelectedStateDesc
                        }
                        .testTag("group_roster_filter_muted"),
                )
            }

            if (!moderationError.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = moderationError,
                    tone = StatusBadgeTone.ERROR,
                    trailingAction = onDismissError?.let { dismiss ->
                        {
                            ThemedIconButton(
                                onClick = dismiss,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("group_roster_error_dismiss"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.social_chat_group_roster_dismiss_error_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    modifier = Modifier.testTag("group_roster_error_banner"),
                )
            }

            // Mirror c1170 / iOS s2101: eject outcome is dynamic —
            // failure stays on the assertive error banner above,
            // success lands here as a neutral polite status with
            // no bottom action and explicit bodySmall (footnote
            // analog); tag matches the iOS identifier.
            if (!moderationStatus.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = moderationStatus,
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodySmall,
                    trailingAction = onDismissStatus?.let { dismiss ->
                        {
                            ThemedIconButton(
                                onClick = dismiss,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("group_roster_status_dismiss"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.social_chat_group_roster_dismiss_status_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    modifier = Modifier.testTag("group_roster_eject_status_banner"),
                )
            }

            if (filteredParticipants.isEmpty()) {
                val emptyText = when (selectedFilter) {
                    GroupRosterFilter.ALL -> stringResource(R.string.social_chat_group_roster_empty)
                    GroupRosterFilter.MODERATORS -> stringResource(R.string.social_chat_group_roster_empty_moderators)
                    GroupRosterFilter.MUTED -> stringResource(R.string.social_chat_group_roster_empty_muted)
                }
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("group_roster_empty_state"),
                )
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) {
                    val stackRowActions = shouldStackCompactRosterActions(containerWidth = maxWidth, canModerate = canModerate)
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .testTag("group_roster_list"),
                    ) {
                        items(filteredParticipants, key = { it.id }) { p ->
                            val pending = pendingMuteOverrides[p.id]
                            val isPending = pending != null
                            val effectiveTextMuted = pending?.first ?: p.isTextMuted
                            val effectiveVoiceMuted = pending?.second ?: p.isVoiceMuted

                            val statusParts = buildList {
                                if (p.isModerator) add(statusModerator)
                                if (effectiveTextMuted) add(statusTextMuted)
                                if (effectiveVoiceMuted) add(statusVoiceMuted)
                                if (p.isSelf) add(statusYou)
                                if (
                                    p.isLiveSessionMember &&
                                    p.messageCount == 0 &&
                                    !p.isModerator &&
                                    !effectiveTextMuted &&
                                    !effectiveVoiceMuted &&
                                    !p.isSelf
                                ) {
                                    add(statusSilent)
                                }
                                if (p.isNearby) {
                                    add(statusNearby)
                                } else if (p.isOnline) {
                                    add(statusOnline)
                                }
                                if (p.isFriend) add(statusFriend)
                                if (p.isSavedContact && !p.isFriend) add(statusContact)
                                if (p.isBlocked) add(statusBlockedPersonally)
                            }
                            val subtitleText = statusParts.ifEmpty { listOf(statusActive) }.joinToString(" · ")
                            val participantActions: @Composable () -> Unit = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (p.isSelf) {
                                        ThemedIconButton(
                                            onClick = { onOpenProfile(p.id, p.name) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_profile", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Avatar.Profile,
                                                contentDescription = stringResource(
                                                    R.string.social_chat_group_roster_open_profile_cd,
                                                    p.name,
                                                ),
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    } else if ((canModerate && onToggleGroupMute != null) || (canEject && onRequestEject != null)) {
                                        if (canModerate && onToggleGroupMute != null) {
                                            val textMuteCd = stringResource(
                                                if (effectiveTextMuted) {
                                                    R.string.social_chat_group_roster_unmute_text_cd
                                                } else {
                                                    R.string.social_chat_group_roster_mute_text_cd
                                                },
                                                p.name,
                                            )
                                            val textMuteState = when {
                                                isPending -> stateUpdatingLabel
                                                effectiveTextMuted -> stateMutedLabel
                                                else -> stateUnmutedLabel
                                            }
                                            ThemedIconButton(
                                                onClick = {
                                                    onToggleGroupMute(p.id, !effectiveTextMuted, effectiveVoiceMuted)
                                                },
                                                enabled = !isPending,
                                                colors = if (effectiveTextMuted) {
                                                    IconButtonDefaults.iconButtonColors(
                                                        containerColor = warnColor.copy(alpha = 0.16f),
                                                        contentColor = warnColor,
                                                    )
                                                } else {
                                                    IconButtonDefaults.iconButtonColors(
                                                        contentColor = cs.onSurfaceVariant,
                                                    )
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .semantics { stateDescription = textMuteState }
                                                    .testTagForPersonId("group_roster_mute_text", p.id),
                                            ) {
                                                Icon(
                                                    imageVector = if (effectiveTextMuted) {
                                                        Icons.Filled.CommentsDisabled
                                                    } else {
                                                        Icons.Filled.ChatBubbleOutline
                                                    },
                                                    contentDescription = textMuteCd,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }

                                            val voiceMuteCd = stringResource(
                                                if (effectiveVoiceMuted) {
                                                    R.string.social_chat_group_roster_unmute_voice_cd
                                                } else {
                                                    R.string.social_chat_group_roster_mute_voice_cd
                                                },
                                                p.name,
                                            )
                                            val voiceMuteState = when {
                                                isPending -> stateUpdatingLabel
                                                effectiveVoiceMuted -> stateMutedLabel
                                                else -> stateUnmutedLabel
                                            }
                                            ThemedIconButton(
                                                onClick = {
                                                    onToggleGroupMute(p.id, effectiveTextMuted, !effectiveVoiceMuted)
                                                },
                                                enabled = !isPending,
                                                colors = if (effectiveVoiceMuted) {
                                                    IconButtonDefaults.iconButtonColors(
                                                        containerColor = warnColor.copy(alpha = 0.16f),
                                                        contentColor = warnColor,
                                                    )
                                                } else {
                                                    IconButtonDefaults.iconButtonColors(
                                                        contentColor = cs.onSurfaceVariant,
                                                    )
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .semantics { stateDescription = voiceMuteState }
                                                    .testTagForPersonId("group_roster_mute_voice", p.id),
                                            ) {
                                                Icon(
                                                    imageVector = if (effectiveVoiceMuted) {
                                                        LinkpointIcons.Media.VoiceMicOff
                                                    } else {
                                                        LinkpointIcons.Media.VoiceMic
                                                    },
                                                    contentDescription = voiceMuteCd,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }

                                        val profileActionTag = personIdTestTag("group_roster_profile", p.id)
                                        val blockActionTag = personIdTestTag("group_roster_block", p.id)
                                        val menuActions = buildList {
                                            add(
                                                OverflowMenuAction(
                                                    label = openProfileLabel,
                                                    icon = LinkpointIcons.Avatar.Profile,
                                                    testTag = profileActionTag,
                                                    onClick = { onOpenProfile(p.id, p.name) },
                                                ),
                                            )
                                            add(
                                                OverflowMenuAction(
                                                    label = if (p.isBlocked) unblockPersonallyLabel else blockPersonallyLabel,
                                                    icon = LinkpointIcons.Action.BlockBan,
                                                    destructive = !p.isBlocked,
                                                    testTag = blockActionTag,
                                                    onClick = { onToggleBlock(p.id, p.name, p.isBlocked) },
                                                ),
                                            )
                                            if (canEject && onRequestEject != null && !p.isOwner) {
                                                val ejectActionTag = personIdTestTag("group_roster_eject", p.id)
                                                add(
                                                    OverflowMenuAction(
                                                        label = ejectMemberLabel,
                                                        icon = LinkpointIcons.Avatar.RemoveBlock,
                                                        enabled = p.id !in pendingEjectIds,
                                                        destructive = true,
                                                        testTag = ejectActionTag,
                                                        onClick = { onRequestEject(p.id, p.name) },
                                                    ),
                                                )
                                            }
                                        }

                                        ThemedOverflowActionMenu(
                                            actions = menuActions,
                                            contentDescription = stringResource(
                                                R.string.social_chat_group_roster_more_options_cd,
                                                p.name,
                                            ),
                                            iconTint = cs.onSurfaceVariant,
                                            triggerTestTag = personIdTestTag("group_roster_more", p.id),
                                            menuTestTag = personIdTestTag("group_roster_more_menu", p.id),
                                        )
                                    } else {
                                        ThemedIconButton(
                                            onClick = { onOpenProfile(p.id, p.name) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_profile", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Avatar.Profile,
                                                contentDescription = stringResource(
                                                    R.string.social_chat_group_roster_open_profile_cd,
                                                    p.name,
                                                ),
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = { onToggleBlock(p.id, p.name, p.isBlocked) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTagForPersonId("group_roster_block", p.id),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.BlockBan,
                                                contentDescription = stringResource(
                                                    if (p.isBlocked) {
                                                        R.string.social_chat_group_roster_unblock_personally_cd
                                                    } else {
                                                        R.string.social_chat_group_roster_block_personally_cd
                                                    },
                                                    p.name,
                                                ),
                                                tint = if (p.isBlocked) cs.primary else cs.error,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            SafeListItem(
                                leadingContent = {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                            .background(if (p.isOnline) okColor else cs.outlineVariant),
                                    )
                                },
                                headlineContent = {
                                    val roleBadgeLabel = p.roleTitle?.trim()?.takeIf { it.isNotEmpty() }
                                        ?: if (p.isOwner) ownerBadgeLabel else null
                                    ThemedFlowActionRow(
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 4.dp,
                                        itemVerticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = p.name,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (roleBadgeLabel != null) {
                                            ThemedStatusBadge(
                                                label = roleBadgeLabel,
                                                tone = if (p.isOwner) {
                                                    StatusBadgeTone.PRIMARY
                                                } else {
                                                    StatusBadgeTone.NEUTRAL
                                                },
                                                modifier = Modifier.testTagForPersonId("group_roster_role", p.id),
                                            )
                                        }
                                        if (p.isVoiceSpeaking) {
                                            ThemedStatusBadge(
                                                label = speakingBadgeLabel,
                                                icon = LinkpointIcons.Media.VoiceMic,
                                                tone = StatusBadgeTone.POSITIVE,
                                                modifier = Modifier.testTagForPersonId("group_roster_voice", p.id),
                                            )
                                        }
                                    }
                                },
                                supportingContent = {
                                    Text(
                                        text = subtitleText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = if (stackRowActions) null else participantActions,
                                bottomContent = if (stackRowActions) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp),
                                            contentAlignment = Alignment.CenterEnd,
                                        ) {
                                            participantActions()
                                        }
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.testTagForPersonId("group_roster_row", p.id),
                            )
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom sheet for starting a new 1-to-1 IM directly from the Messages tab.
 * Presents dedicated `FRIENDS`, `NEARBY`, and `SEARCH` tabs with online status dots,
 * distance-sorted meter pills, inline friendship controls (`FRIEND`, pending, `OFFERED`, `ADD`),
 * and direct UUID fallback while excluding the resident's own avatar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImComposeResidentSheet(
    host: ViewerHost,
    isConnected: Boolean,
    onDismiss: () -> Unit,
    onSelectResident: (peerId: UUID, peerName: String) -> Unit,
) {
    val context = LocalContext.current
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
    val selfId = host.session.selfId

    var selectedTab by remember { mutableStateOf(ImComposeTab.FRIENDS) }
    var searchQuery by remember { mutableStateOf("") }
    var sendingFriendRequests by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val trimmedQuery = searchQuery.trim()
    val fallbackUuid = remember(trimmedQuery, selfId) {
        parseFallbackUuid(trimmedQuery)?.takeIf { it != selfId }
    }
    val friendIds = remember(friends) { friends.mapTo(HashSet()) { it.id } }

    LaunchedEffect(friends, nearby) {
        val unknownIds = buildList {
            friends.forEach { if (it.name.isNullOrBlank()) add(it.id) }
            nearby.forEach { if (it.name.isNullOrBlank()) add(it.id) }
        }
        if (unknownIds.isNotEmpty()) {
            host.session.requestAvatarNames(unknownIds)
        }
    }

    LaunchedEffect(fallbackUuid) {
        if (fallbackUuid != null && knownNames[fallbackUuid].isNullOrBlank()) {
            host.session.requestAvatarNames(listOf(fallbackUuid))
        }
    }

    LaunchedEffect(selectedTab, trimmedQuery, isConnected, fallbackUuid) {
        if (selectedTab == ImComposeTab.SEARCH && isConnected && trimmedQuery.length >= 2 && fallbackUuid == null) {
            delay(250)
            host.session.searchPeople(trimmedQuery)
        }
    }

    val tabEntries = remember {
        listOf(
            SubViewEntry(
                id = ImComposeTab.FRIENDS.id,
                code = "01",
                labelRes = R.string.chat_im_compose_tab_friends,
                shortLabelRes = R.string.chat_im_compose_tab_friends,
            ),
            SubViewEntry(
                id = ImComposeTab.NEARBY.id,
                code = "02",
                labelRes = R.string.chat_im_compose_tab_nearby,
                shortLabelRes = R.string.chat_im_compose_tab_nearby,
            ),
            SubViewEntry(
                id = ImComposeTab.SEARCH.id,
                code = "03",
                labelRes = R.string.chat_im_compose_tab_search,
                shortLabelRes = R.string.chat_im_compose_tab_search,
            ),
        )
    }

    val rows = remember(
        selectedTab,
        trimmedQuery,
        friends,
        nearby,
        gridSearch.people,
        knownNames,
        selfId,
        fallbackUuid,
        context,
    ) {
        val baseRows = when (selectedTab) {
            ImComposeTab.FRIENDS -> buildImComposeFriends(
                query = trimmedQuery,
                friends = friends,
                knownNames = knownNames,
                selfId = selfId,
                context = context,
            )

            ImComposeTab.NEARBY -> buildImComposeNearby(
                query = trimmedQuery,
                nearbyAvatars = nearby,
                friends = friends,
                knownNames = knownNames,
                selfId = selfId,
                context = context,
            )

            ImComposeTab.SEARCH -> buildImComposeSearchResults(
                query = trimmedQuery,
                directoryPeople = gridSearch.people,
                friends = friends,
                selfId = selfId,
                context = context,
            )
        }
        if (fallbackUuid != null && baseRows.none { it.agentId == fallbackUuid }) {
            val resolvedName = resolveResidentDisplayName(knownNames[fallbackUuid], null, context)
            listOf(
                ImComposeResidentItem(
                    agentId = fallbackUuid,
                    name = resolvedName,
                    isFriend = fallbackUuid in friendIds,
                    isDirectUuid = true,
                ),
            ) + baseRows
        } else {
            baseRows
        }
    }

    val disconnectedAddMessage = stringResource(R.string.chat_im_compose_disconnected_add_friend)
    val disconnectedSearchMessage = stringResource(R.string.shell_reconnecting_action_unavailable)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = stringResource(R.string.chat_im_compose_title),
        subtitle = stringResource(R.string.chat_im_compose_subtitle),
        onClose = onDismiss,
        scrollableBody = false,
        compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 160.dp,
        modifier = Modifier.testTag("im_compose_resident_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        ThemedSegmentedSubViewBar(
            entries = tabEntries,
            selectedId = selectedTab.id,
            onSelect = { selectedId ->
                ImComposeTab.entries.firstOrNull { it.id == selectedId }?.let { nextTab ->
                    selectedTab = nextTab
                    statusMessage = null
                }
            },
            scrollable = false,
            rowTestTag = "im_compose_tab_bar",
            testTagProvider = { entry -> "im_compose_tab_${entry.id}" },
            modifier = Modifier.fillMaxWidth(),
        )

        val searchPlaceholderRes = when (selectedTab) {
            ImComposeTab.FRIENDS,
            ImComposeTab.NEARBY,
            -> R.string.chat_im_compose_filter_placeholder

            ImComposeTab.SEARCH -> R.string.chat_im_compose_search_people_placeholder
        }

        ThemedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                statusMessage = null
            },
            accessibilityLabel = stringResource(
                if (selectedTab == ImComposeTab.SEARCH) {
                    R.string.chat_im_compose_search_people_label
                } else {
                    R.string.chat_im_compose_filter_placeholder
                },
            ),
            placeholder = {
                Text(stringResource(searchPlaceholderRes))
            },
            leadingIcon = {
                Icon(LinkpointIcons.Action.Search, contentDescription = null)
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = {
                            searchQuery = ""
                            statusMessage = null
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(R.string.chat_im_compose_clear_search_cd),
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("im_compose_search_input"),
        )

        statusMessage?.let { feedback ->
            ThemedInlineStatusBanner(
                message = feedback,
                tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("im_compose_status_message"),
            )
        }

        val renderResidentList: @Composable (List<ImComposeResidentItem>) -> Unit = { visibleRows ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveSheetListHeight(
                        columnScope = this,
                        phoneMaxHeight = 360.dp,
                        useWeightOnBottomSheet = true,
                    )
                    .testTag("im_compose_resident_list"),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                items(visibleRows.indices.toList(), key = { idx -> visibleRows[idx].agentId }) { index ->
                    val item = visibleRows[index]
                    val relationship = resolvePeopleSearchRelationship(
                        agentId = item.agentId,
                        selfId = selfId,
                        friendIds = friendIds,
                        outgoingFriendRequests = outgoingFriendRequests,
                    )
                    val friendActionState = when {
                        item.isDirectUuid -> ImComposeFriendActionState.NONE

                        selectedTab == ImComposeTab.SEARCH -> resolveImComposeFriendActionState(
                            relationship = relationship,
                            isSending = item.agentId in sendingFriendRequests,
                            showFriendBadge = true,
                        )

                        selectedTab == ImComposeTab.NEARBY -> resolveImComposeFriendActionState(
                            relationship = relationship,
                            isSending = item.agentId in sendingFriendRequests,
                            showFriendBadge = false,
                        )

                        else -> ImComposeFriendActionState.NONE
                    }
                    ImComposeResidentCard(
                        item = item,
                        tab = selectedTab,
                        friendActionState = friendActionState,
                        highlightImAction = index == 0 && (item.online == true || selectedTab == ImComposeTab.FRIENDS),
                        onOpenIm = { onSelectResident(item.agentId, item.name) },
                        onAddFriend = {
                            if (!isConnected) {
                                statusMessage = disconnectedAddMessage
                                statusIsError = true
                            } else if (item.agentId != selfId && item.agentId !in sendingFriendRequests) {
                                statusMessage = null
                                sendingFriendRequests = sendingFriendRequests + item.agentId
                                try {
                                    val dispatched = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedAddMessage,
                                        onDisconnected = {
                                            statusMessage = it
                                            statusIsError = true
                                        },
                                    ) {
                                        host.session.sendFriendRequest(item.agentId)
                                    }
                                    if (dispatched) {
                                        statusMessage = context.getString(
                                            R.string.group_member_friend_request_sent,
                                            LocaleFormatters.isolateBidi(item.name),
                                        )
                                        statusIsError = false
                                    }
                                } finally {
                                    sendingFriendRequests = sendingFriendRequests - item.agentId
                                }
                            }
                        },
                    )
                }
            }
        }

        if (selectedTab == ImComposeTab.SEARCH && fallbackUuid == null && trimmedQuery.length >= 2) {
            ImComposeSearchAsyncResults(
                gridSearch = gridSearch,
                rows = rows,
                query = trimmedQuery,
                isConnected = isConnected,
                unavailableMessage = disconnectedSearchMessage,
                onRetry = {
                    statusMessage = null
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedSearchMessage,
                        onDisconnected = {
                            statusMessage = it
                            statusIsError = true
                        },
                    ) {
                        host.session.searchPeople(trimmedQuery)
                    }
                },
                loadedContent = renderResidentList,
            )
        } else if (rows.isEmpty()) {
            val emptyText = when (selectedTab) {
                ImComposeTab.FRIENDS -> stringResource(
                    if (trimmedQuery.isEmpty()) {
                        R.string.chat_im_compose_empty_friends
                    } else {
                        R.string.chat_im_compose_empty_friends_filtered
                    },
                )

                ImComposeTab.NEARBY -> stringResource(
                    if (trimmedQuery.isEmpty()) {
                        R.string.chat_im_compose_empty_nearby
                    } else {
                        R.string.chat_im_compose_empty_nearby_filtered
                    },
                )

                ImComposeTab.SEARCH -> stringResource(R.string.chat_im_compose_empty_search_prompt)
            }
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = density.cardPadding)
                    .testTag("im_compose_empty_state"),
            )
        } else {
            renderResidentList(rows)
        }
    }
}

internal data class ImComposeResidentShapeTokens(
    val avatarShape: Shape,
    val statusDotShape: Shape,
)

internal fun resolveImComposeResidentShapeTokens(look: ResolvedLook): ImComposeResidentShapeTokens = ImComposeResidentShapeTokens(
    avatarShape = look.badgeShape,
    statusDotShape = look.statusDotShape,
)

@Composable
private fun ImComposeResidentCard(
    item: ImComposeResidentItem,
    tab: ImComposeTab,
    friendActionState: ImComposeFriendActionState,
    highlightImAction: Boolean,
    onOpenIm: () -> Unit,
    onAddFriend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val shapes = resolveImComposeResidentShapeTokens(look)
    val distanceLabel = remember(item.distanceMeters) {
        formatImComposeDistancePill(item.distanceMeters)
    }
    val subtitle = when {
        item.isDirectUuid -> stringResource(R.string.chat_im_compose_uuid_source)

        tab == ImComposeTab.FRIENDS -> when (item.online) {
            true -> stringResource(R.string.chat_im_compose_meta_friend_online)
            false -> stringResource(R.string.chat_im_compose_meta_friend_offline)
            null -> stringResource(R.string.social_people_badge_friend)
        }

        tab == ImComposeTab.NEARBY -> if (item.isFriend) {
            stringResource(R.string.chat_im_compose_meta_friend_nearby)
        } else {
            stringResource(R.string.chat_im_compose_meta_nearby_resident)
        }

        else -> when (item.online) {
            true -> stringResource(R.string.presence_status_online)
            false -> stringResource(R.string.presence_status_offline)
            null -> stringResource(R.string.social_people_status_unknown)
        }
    }
    val showStatusDot = !item.isDirectUuid && (tab == ImComposeTab.FRIENDS || item.online != null)
    val isOnline = item.online == true
    val showMonogram = item.isFriend || tab == ImComposeTab.FRIENDS
    val monogram = remember(item.name) { residentMonogramInitials(item.name) }
    val imActionLabel = stringResource(R.string.social_profile_action_im)
    val imActionCd = stringResource(R.string.chat_im_compose_action_im_cd, item.name)
    val addActionLabel = stringResource(R.string.chat_im_compose_action_add)
    val addActionCd = stringResource(R.string.chat_im_compose_action_add_cd, item.name)
    val pendingLabel = stringResource(R.string.chat_im_compose_action_pending)
    val pendingCd = stringResource(R.string.chat_im_compose_action_pending_cd, item.name)
    val offeredLabel = stringResource(R.string.chat_im_compose_action_offered)
    val friendBadgeLabel = stringResource(R.string.chat_im_compose_action_friend)

    ThemedClickableSurface(
        onClick = onOpenIm,
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        color = cs.surfaceContainerLow,
        border = look.cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTagForPersonId("im_compose_resident_row", item.agentId),
    ) {
        AdaptiveContentActionRow(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
            content = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val avatarSize = scaledAvatarSize(40.dp)
                    Box(
                        modifier = Modifier.defaultMinSize(minWidth = avatarSize, minHeight = avatarSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        val avatarBorder = look.cardBorder
                        ThemedInitialsBadge(
                            text = if (showMonogram) monogram else "",
                            baseSize = 40.dp,
                            containerColor = cs.surfaceContainerHigh,
                            contentColor = if (isOnline) cs.onSurface else cs.onSurfaceVariant,
                            modifier = Modifier.testTagForPersonId("im_compose_avatar", item.agentId),
                            shape = shapes.avatarShape,
                            textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            border = avatarBorder,
                            fallbackContent = {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.Profile,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                        )
                        if (showStatusDot) {
                            val dotCd = stringResource(
                                if (isOnline) R.string.presence_status_online else R.string.presence_status_offline,
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(11.dp)
                                    .clip(shapes.statusDotShape)
                                    .background(if (isOnline) lp.ok else cs.outline)
                                    .themedBorder(
                                        color = cs.surfaceContainerLow,
                                        width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                                        shape = shapes.statusDotShape,
                                        enforceContrast = false,
                                        allowOnRetroBevel = true,
                                    )
                                    .semantics { contentDescription = dotCd }
                                    .testTagForPersonId(
                                        if (isOnline) "im_compose_online_dot" else "im_compose_offline_dot",
                                        item.agentId,
                                    ),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = {
                if (distanceLabel != null) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.surfaceContainer,
                        // guardrail-allow-literal-content-padding: compact distance badge pill
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTagForPersonId("im_compose_distance_pill", item.agentId),
                    ) {
                        Text(
                            text = distanceLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                when (friendActionState) {
                    ImComposeFriendActionState.FRIEND -> {
                        ThemedStatusBadge(
                            label = friendBadgeLabel,
                            tone = StatusBadgeTone.POSITIVE,
                            stateDescriptionText = friendBadgeLabel,
                            modifier = Modifier.testTagForPersonId("im_compose_friend_badge", item.agentId),
                        )
                    }

                    ImComposeFriendActionState.PENDING -> {
                        Box(
                            modifier = Modifier
                                .clip(look.badgeShape)
                                .background(cs.surfaceContainerHigh)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .semantics { contentDescription = pendingCd }
                                .testTagForPersonId("im_compose_pending_badge", item.agentId),
                        ) {
                            Text(
                                text = pendingLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    ImComposeFriendActionState.OFFERED -> {
                        ThemedStatusBadge(
                            label = offeredLabel,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = offeredLabel,
                            modifier = Modifier.testTagForPersonId("im_compose_offered_badge", item.agentId),
                        )
                    }

                    ImComposeFriendActionState.ADD -> {
                        ThemedButton(
                            onClick = onAddFriend,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = addActionCd }
                                .testTagForPersonId("im_compose_add_friend_button", item.agentId),
                        ) {
                            Text(
                                text = addActionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    ImComposeFriendActionState.NONE -> Unit
                }

                ThemedButton(
                    onClick = onOpenIm,
                    variant = if (highlightImAction) {
                        ThemedButtonVariant.PRIMARY
                    } else {
                        ThemedButtonVariant.OUTLINED
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = imActionCd }
                        .testTagForPersonId("im_compose_im_button", item.agentId),
                ) {
                    Text(
                        text = imActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        )
    }
}

/**
 * Reusable multi-select resident picker bottom sheet for inviting additional participants into an
 * active conference or escalating a 1:1 IM into a new conference. Uses [buildResidentSuggestions]
 * to merge directory people, nearby avatars, and friends while excluding `selfId` and [excludedIds].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConferenceParticipantPickerSheet(
    host: ViewerHost,
    isConnected: Boolean,
    title: String,
    subtitle: String,
    confirmLabel: (selectedCount: Int) -> String,
    excludedIds: Set<UUID>,
    onDismiss: () -> Unit,
    onConfirm: (selectedIds: List<UUID>) -> Unit,
    modifier: Modifier = Modifier,
    infoNote: String? = null,
    isSubmitting: Boolean = false,
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val selfId = host.session.selfId
    var searchQuery by remember { mutableStateOf("") }
    var selectedMap by remember { mutableStateOf<Map<UUID, String>>(emptyMap()) }
    val trimmedQuery = searchQuery.trim()
    val eligibleSelection = remember(selectedMap, excludedIds) {
        if (excludedIds.isEmpty()) {
            selectedMap
        } else {
            selectedMap.filterKeys { it !in excludedIds }
        }
    }

    LaunchedEffect(excludedIds) {
        if (excludedIds.isNotEmpty() && selectedMap.keys.any { it in excludedIds }) {
            selectedMap = selectedMap - excludedIds
        }
    }

    LaunchedEffect(friends, nearby) {
        val unknownIds = buildList {
            friends.forEach { if (it.name.isNullOrBlank()) add(it.id) }
            nearby.forEach { if (it.name.isNullOrBlank()) add(it.id) }
        }
        if (unknownIds.isNotEmpty()) {
            host.session.requestAvatarNames(unknownIds)
        }
    }

    LaunchedEffect(trimmedQuery, isConnected) {
        if (isConnected && trimmedQuery.length >= 2) {
            delay(250)
            host.session.searchPeople(trimmedQuery)
        }
    }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val suggestions = remember(
        trimmedQuery,
        gridSearch.people,
        nearby,
        friends,
        knownNames,
        selfId,
        excludedIds,
        residentSourceLabels,
    ) {
        val merged = buildResidentSuggestions(
            query = trimmedQuery,
            directoryPeople = gridSearch.people,
            nearbyAvatars = nearby,
            friends = friends,
            knownNames = knownNames,
            selfId = selfId,
            sourceLabels = residentSourceLabels,
        )
        filterResidentSuggestionsExcluding(merged, excludedIds)
    }

    fun toggleResident(id: UUID, name: String) {
        if (isSubmitting) return
        if (id in selectedMap) {
            selectedMap = selectedMap - id
        } else if (id !in excludedIds) {
            selectedMap = selectedMap + (id to name)
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    ThemedBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState,
        title = title,
        subtitle = subtitle,
        onClose = { if (!isSubmitting) onDismiss() },
        canDismiss = !isSubmitting,
        scrollableBody = false,
        modifier = modifier.testTag("conference_participant_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            ThemedButton(
                onClick = { onConfirm(eligibleSelection.keys.toList()) },
                enabled = eligibleSelection.isNotEmpty() && !isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("conference_picker_confirm_button"),
            ) {
                Text(
                    text = confirmLabel(eligibleSelection.size),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            if (!infoNote.isNullOrBlank()) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("conference_picker_info_note"),
                ) {
                    Text(
                        text = infoNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
            }

            ThemedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                accessibilityLabel = stringResource(R.string.chat_conference_picker_search_placeholder),
                placeholder = {
                    Text(stringResource(R.string.chat_conference_picker_search_placeholder))
                },
                leadingIcon = {
                    Icon(LinkpointIcons.Action.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.chat_im_compose_clear_search_cd),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("conference_picker_search_input"),
            )

            if (eligibleSelection.isNotEmpty()) {
                val selectedEntries = eligibleSelection.entries.toList()
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("conference_picker_selected_chips"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    items(selectedEntries, key = { it.key }) { (selectedId, selectedName) ->
                        ThemedChip(
                            selected = true,
                            enabled = !isSubmitting,
                            onClick = { toggleResident(selectedId, selectedName) },
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Text(
                                        text = selectedName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(
                                            R.string.chat_conference_picker_remove_chip_cd,
                                            LocaleFormatters.isolateBidi(selectedName),
                                        ),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            },
                            modifier = Modifier.testTagForPersonId("conference_picker_selected_chip", selectedId),
                        )
                    }
                }
            }

            if (suggestions.isEmpty()) {
                Text(
                    text = stringResource(
                        if (trimmedQuery.isEmpty()) {
                            R.string.chat_conference_picker_empty_initial
                        } else {
                            R.string.chat_conference_picker_empty
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                        .testTag("conference_picker_empty"),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveSheetListHeight(this, phoneMaxHeight = 320.dp, useWeightOnBottomSheet = true)
                        .testTag("conference_picker_list"),
                ) {
                    items(suggestions, key = { it.agentId }) { suggestion ->
                        val isSelected = suggestion.agentId in eligibleSelection
                        ThemedClickableSurface(
                            onClick = { toggleResident(suggestion.agentId, suggestion.name) },
                            color = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .testTagForPersonId("conference_picker_row", suggestion.agentId),
                        ) {
                            SafeListItem(
                                containerColor = Color.Transparent,
                                leadingContent = {
                                    ThemedInitialsBadge(
                                        text = residentMonogramInitials(suggestion.name),
                                        baseSize = 40.dp,
                                        containerColor = cs.surfaceContainerHighest,
                                        contentColor = if (isSelected) cs.primary else cs.onSurfaceVariant,
                                        shape = LocalLinkpointLook.current.chipShape,
                                        textStyle = MaterialTheme.typography.labelLarge,
                                    )
                                },
                                headlineContent = {
                                    Text(
                                        text = suggestion.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = suggestion.source,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = {
                                    ThemedCheckbox(
                                        checked = isSelected,
                                        enabled = !isSubmitting,
                                        onCheckedChange = { toggleResident(suggestion.agentId, suggestion.name) },
                                        modifier = Modifier.testTagForPersonId("conference_picker_checkbox", suggestion.agentId),
                                    )
                                },
                            )
                        }
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }
                }
            }
        }
    }
}

@Composable
internal fun QueuedChatBubble(
    queued: QueuedChatMessage,
    onCancel: (() -> Unit)?,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    showChatTimestamps: Boolean = true,
    showChatTimestampSeconds: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isQuietCard = look.look.card == CardStyle.QUIET
    val isFailed = queued.status == QueuedChatStatus.FAILED
    val statusText = when (queued.status) {
        QueuedChatStatus.PENDING -> stringResource(R.string.chat_queued_will_send_on_reconnect)
        QueuedChatStatus.SENDING -> stringResource(R.string.chat_queued_sending)
        QueuedChatStatus.FAILED -> stringResource(R.string.chat_queued_failed)
    }
    val accentColor = if (isFailed) cs.error else lp.warn
    val bubbleBg = if (isFailed) {
        cs.themedSubtleContainerTint(ContainerTone.ERROR)
    } else {
        cs.themedSubtleContainerTint(ContainerTone.TERTIARY, alpha = 0.12f)
    }
    val rowSurfaceStyle = resolveQueuedChatRowSurfaceStyle(
        look = look,
        colorScheme = cs,
        rawAccentColor = accentColor,
        bubbleBg = bubbleBg,
        bubbleBorder = accentColor.copy(alpha = 0.50f),
    )
    val locale = Locale.getDefault()
    val time = remember(queued.enqueuedAtMs, showChatTimestamps, showChatTimestampSeconds, locale) {
        formatChatTimestamp(queued.enqueuedAtMs, showChatTimestamps, showChatTimestampSeconds, locale = locale)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_queued_row_${queued.clientId}"),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .semantics(mergeDescendants = true) {},
        ) {
            Icon(
                imageVector = if (isFailed) Icons.Filled.SyncProblem else LinkpointIcons.Status.PresenceAway,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (time != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "· $time",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = rowSurfaceStyle.containerColor,
            border = rowSurfaceStyle.border,
            borderColor = rowSurfaceStyle.borderColor,
            useDefaultBorder = rowSurfaceStyle.useDefaultBorder,
            modifier = Modifier
                .then(
                    if (isQuietCard) {
                        Modifier.fillMaxWidth().clip(look.cardShape).chatTranscriptRowDecoration(rowSurfaceStyle)
                    } else {
                        Modifier.widthIn(max = 320.dp)
                    },
                )
                .testTag("chat_queued_surface_${queued.clientId}"),
        ) {
            Column(
                modifier = Modifier
                    .padding(start = rowSurfaceStyle.startAccentBarWidth)
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = queued.text,
                    style = MaterialTheme.typography.bodyMedium.scaledBy(chatFontSize),
                    color = cs.onSurface,
                )
                if (onCancel != null && queued.status != QueuedChatStatus.SENDING) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ThemedButton(
                            onClick = onCancel,
                            variant = ThemedButtonVariant.TEXT,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("chat_queued_cancel_${queued.clientId}"),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_queued_cancel),
                                style = MaterialTheme.typography.labelMedium,
                                color = accentColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PreviousSessionDivider(
    onOpenFullLog: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .testTag("chat_previous_session_divider"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedHorizontalDivider(
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.chat_previous_session_divider),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        ThemedHorizontalDivider(
            modifier = Modifier.weight(1f),
        )
        if (onOpenFullLog != null) {
            ThemedButton(
                onClick = onOpenFullLog,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                modifier = Modifier.testTag("chat_history_full_log_button"),
            ) {
                Text(
                    text = stringResource(R.string.chat_previous_session_full_log),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
        }
    }
}
