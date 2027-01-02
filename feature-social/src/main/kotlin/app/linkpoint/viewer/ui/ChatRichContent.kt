package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatMessageActionSheet(
    target: ChatMessageActionTarget,
    onDismiss: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onCopyMessage: (String) -> Unit,
    onToggleBlock: (UUID, String, Boolean, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onSendIm: ((UUID, String) -> Unit)? = null,
    onFocusCamera: ((UUID, String) -> Unit)? = null,
    onQuoteReply: ((ChatMessageActionTarget) -> Unit)? = null,
    onMentionSender: ((ChatMessageActionTarget) -> Unit)? = null,
    onTranslateMessage: ((ChatMessageActionTarget) -> Unit)? = null,
    onToggleOriginal: ((Long) -> Unit)? = null,
    onOpenLink: ((String) -> Unit)? = null,
    onCopyLink: ((String) -> Unit)? = null,
    onClipToEvidenceLocker: ((ChatMessageActionTarget) -> Unit)? = null,
    onToggleBookmark: ((ChatMessageActionTarget) -> Unit)? = null,
) {
    val residentFallback = stringResource(ViewerResourceBridge.stringResByName("notif_fallback_resident", "Resident"))
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val detectedLinks = remember(target.bodyText) { SlurlParser.extractInlineLinks(target.bodyText) }
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = target.senderName.ifBlank { residentFallback },
        subtitle = stringResource(ViewerResourceBridge.stringResByName("social_chat_message_actions", "Message Actions")),
        onClose = onDismiss,
        scrollableBody = true,
        modifier = modifier.testTag("chat_message_action_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                    Icon(LinkpointIcons.Avatar.Profile, contentDescription = null, tint = contentCs.onSurfaceVariant)
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_open_profile),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        if (onFocusCamera != null && target.canFocusCamera && target.senderId != null) {
            ThemedButton(
                onClick = {
                    onFocusCamera(target.senderId, target.senderName.ifBlank { residentFallback })
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                colors = ButtonDefaults.textButtonColors(
                    containerColor = contentCs.secondaryContainer,
                    contentColor = contentCs.onSecondaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_focus_camera"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.FocusCamera,
                        contentDescription = null,
                        tint = contentCs.onSecondaryContainer,
                    )
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_focus_camera),
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSecondaryContainer,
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
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, tint = contentCs.onSurfaceVariant)
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_send_im),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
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
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, tint = contentCs.onSurfaceVariant)
                Text(
                    text = stringResource(FeatureSocialR.string.social_chat_copy_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentCs.onSurface,
                )
            }
        }
        if (onQuoteReply != null && target.canQuoteReply && target.bodyText.isNotBlank()) {
            ThemedButton(
                onClick = {
                    onQuoteReply(target)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_quote_reply"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Comms.Reply, contentDescription = null, tint = contentCs.primary)
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_quote_reply),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        if (
            onMentionSender != null &&
            target.canMentionSender &&
            !target.namesHidden &&
            !target.isObject &&
            !target.isOutgoing &&
            target.senderName.isNotBlank()
        ) {
            ThemedButton(
                onClick = {
                    onMentionSender(target)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_mention_sender"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Avatar.AccountCircle, contentDescription = null, tint = contentCs.primary)
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_mention_sender),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        if (onToggleBookmark != null) {
            ThemedButton(
                onClick = {
                    onToggleBookmark(target)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_bookmark"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = if (target.isBookmarked) {
                            LinkpointIcons.World.Bookmark
                        } else {
                            LinkpointIcons.World.BookmarkAdd
                        },
                        contentDescription = null,
                        tint = if (target.isBookmarked) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            if (target.isBookmarked) {
                                FeatureSocialR.string.social_chat_remove_bookmark
                            } else {
                                FeatureSocialR.string.social_chat_save_bookmark
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        detectedLinks.forEachIndexed { idx, link ->
            val shortTarget = link.rawUri
                .removePrefix("https://")
                .removePrefix("http://")
                .take(28)
            val openLabel = if (detectedLinks.size == 1) {
                stringResource(ViewerResourceBridge.stringResByName("chat_link_open_link", "Open link"))
            } else {
                stringResource(ViewerResourceBridge.stringResByName("chat_link_open_specific_link", "Open link: %1\$s"), shortTarget)
            }
            val copyLabel = if (detectedLinks.size == 1) {
                stringResource(ViewerResourceBridge.stringResByName("chat_link_copy_link", "Copy link"))
            } else {
                stringResource(ViewerResourceBridge.stringResByName("chat_link_copy_specific_link", "Copy link: %1\$s"), shortTarget)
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
                        Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, tint = contentCs.primary)
                        Text(
                            text = openLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentCs.onSurface,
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
                    Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null, tint = contentCs.primary)
                    Text(
                        text = copyLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (target.canTranslate && (onTranslateMessage != null || onToggleOriginal != null)) {
            val showingTranslated = target.isTranslated && !target.showingOriginal
            val actionLabel = when {
                showingTranslated -> stringResource(ViewerResourceBridge.stringResByName("social_chat_show_original", "Show original"))
                target.isTranslated -> stringResource(ViewerResourceBridge.stringResByName("social_chat_show_translation", "Show translation"))
                else -> stringResource(ViewerResourceBridge.stringResByName("social_chat_translate_action", "Translate"))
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
                    Icon(LinkpointIcons.System.Locale, contentDescription = null, tint = contentCs.primary)
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        if (onClipToEvidenceLocker != null) {
            ThemedButton(
                onClick = {
                    onClipToEvidenceLocker(target)
                    onDismiss()
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_message_action_clip_evidence"),
                contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, tint = contentCs.error)
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_clip_evidence),
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
        if (target.canBlock && target.senderId != null) {
            val actionColor = if (target.isMuted) contentCs.primary else contentCs.error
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
                            if (target.isMuted) FeatureSocialR.string.social_chat_unblock_resident else FeatureSocialR.string.social_chat_block_resident,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = actionColor,
                    )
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
fun ImComposeResidentSheet(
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
                labelRes = FeatureSocialR.string.chat_im_compose_tab_friends,
                shortLabelRes = FeatureSocialR.string.chat_im_compose_tab_friends,
            ),
            SubViewEntry(
                id = ImComposeTab.NEARBY.id,
                code = "02",
                labelRes = FeatureSocialR.string.chat_im_compose_tab_nearby,
                shortLabelRes = FeatureSocialR.string.chat_im_compose_tab_nearby,
            ),
            SubViewEntry(
                id = ImComposeTab.SEARCH.id,
                code = "03",
                labelRes = FeatureSocialR.string.chat_im_compose_tab_search,
                shortLabelRes = FeatureSocialR.string.chat_im_compose_tab_search,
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

    val disconnectedAddMessage = stringResource(FeatureSocialR.string.chat_im_compose_disconnected_add_friend)
    val disconnectedSearchMessage = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalLinkpointDensity.current
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = stringResource(FeatureSocialR.string.chat_im_compose_title),
        subtitle = stringResource(FeatureSocialR.string.chat_im_compose_subtitle),
        onClose = onDismiss,
        scrollableBody = false,
        compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 190.dp,
        modifier = Modifier.testTag("im_compose_resident_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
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
            -> FeatureSocialR.string.chat_im_compose_filter_placeholder

            ImComposeTab.SEARCH -> FeatureSocialR.string.chat_im_compose_search_people_placeholder
        }

        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                statusMessage = null
            },
            accessibilityLabel = stringResource(
                if (selectedTab == ImComposeTab.SEARCH) {
                    FeatureSocialR.string.chat_im_compose_search_people_label
                } else {
                    FeatureSocialR.string.chat_im_compose_filter_placeholder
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
                            contentDescription = stringResource(FeatureSocialR.string.chat_im_compose_clear_search_cd),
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
            val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            CompactChromeAdaptiveList(
                items = visibleRows.withIndex().toList(),
                key = { it.value.agentId },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (!isUnifiedScroll) {
                            Modifier.adaptiveSheetListHeight(columnScope = this, phoneMaxHeight = 360.dp, useWeightOnBottomSheet = true)
                        } else {
                            Modifier
                        },
                    )
                    .testTag("im_compose_resident_list"),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) { (index, item) ->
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
                                        ViewerResourceBridge.stringResByName("group_member_friend_request_sent", "Friend request sent to %1\$s."),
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
                        FeatureSocialR.string.chat_im_compose_empty_friends
                    } else {
                        FeatureSocialR.string.chat_im_compose_empty_friends_filtered
                    },
                )

                ImComposeTab.NEARBY -> stringResource(
                    if (trimmedQuery.isEmpty()) {
                        FeatureSocialR.string.chat_im_compose_empty_nearby
                    } else {
                        FeatureSocialR.string.chat_im_compose_empty_nearby_filtered
                    },
                )

                ImComposeTab.SEARCH -> stringResource(FeatureSocialR.string.chat_im_compose_empty_search_prompt)
            }
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = density.cardPadding)
                    .linkpointPoliteStatus()
                    .testTag("im_compose_empty_state"),
            )
        } else {
            renderResidentList(rows)
        }
    }
}

/**
 * Reusable multi-select resident picker bottom sheet for inviting additional participants into an
 * active conference or escalating a 1:1 IM into a new conference. Uses [buildResidentSuggestions]
 * to merge directory people, nearby avatars, and friends while excluding `selfId` and [excludedIds].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConferenceParticipantPickerSheet(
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

    ThemedBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = title,
        subtitle = subtitle,
        onClose = { if (!isSubmitting) onDismiss() },
        canDismiss = !isSubmitting,
        scrollableBody = false,
        compactBodyHeaderReserve = 160.dp * currentEffectiveFontScale().coerceAtLeast(1f),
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
        val contentCs = MaterialTheme.colorScheme
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier)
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
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                    )
                }
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                accessibilityLabel = stringResource(FeatureSocialR.string.chat_conference_picker_search_placeholder),
                placeholder = {
                    Text(stringResource(FeatureSocialR.string.chat_conference_picker_search_placeholder))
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
                                contentDescription = stringResource(FeatureSocialR.string.chat_im_compose_clear_search_cd),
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
                            selected = null,
                            active = true,
                            role = Role.Button,
                            contentDescription = stringResource(
                                ViewerResourceBridge.stringResByName("chat_conference_picker_remove_chip_cd", "Remove %1\$s"),
                                LocaleFormatters.isolateBidi(selectedName),
                            ),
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
                                        contentDescription = null,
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
                            FeatureSocialR.string.chat_conference_picker_empty_initial
                        } else {
                            FeatureSocialR.string.chat_conference_picker_empty
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                        .linkpointPoliteStatus()
                        .testTag("conference_picker_empty"),
                )
            } else {
                CompactChromeAdaptiveList(
                    items = suggestions,
                    key = { it.agentId },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (!isUnifiedScroll) {
                                Modifier.adaptiveSheetListHeight(this, phoneMaxHeight = 320.dp, useWeightOnBottomSheet = true)
                            } else {
                                Modifier
                            },
                        )
                        .testTag("conference_picker_list"),
                ) { suggestion ->
                    val isSelected = suggestion.agentId in eligibleSelection
                    val rowInteractionSource = remember(suggestion.agentId) { MutableInteractionSource() }
                    val tileShape = LocalLinkpointLook.current.tileShape
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = Color.Transparent,
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp)
                            .themedInteractiveState(
                                interactionSource = rowInteractionSource,
                                enabled = !isSubmitting,
                                shape = tileShape,
                            )
                            .audioToggleable(
                                value = isSelected,
                                interactionSource = rowInteractionSource,
                                indication = LocalIndication.current,
                                enabled = !isSubmitting,
                                role = Role.Checkbox,
                                onValueChange = { toggleResident(suggestion.agentId, suggestion.name) },
                            )
                            .testTagForPersonId("conference_picker_row", suggestion.agentId),
                    ) {
                        SafeListItem(
                            containerColor = Color.Transparent,
                            leadingContent = {
                                ThemedInitialsBadge(
                                    text = residentMonogramInitials(suggestion.name),
                                    baseSize = 40.dp,
                                    containerColor = contentCs.surfaceContainerHighest,
                                    contentColor = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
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
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                ThemedCheckbox(
                                    checked = isSelected,
                                    enabled = !isSubmitting,
                                    onCheckedChange = null,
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
