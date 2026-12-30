package app.linkpoint.viewer.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.tools.DetectedInlineLink
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerGroupVerb
import app.linkpoint.core.tools.ViewerUriAction
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.theme.searchHighlightColors
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import app.linkpoint.viewer.host.ViewerResourceBridge

/** Session-scoped reactive resident name map flow provided by `Root` for inline SLURL name tokens. */
val LocalAvatarNamesFlow = staticCompositionLocalOf<StateFlow<Map<UUID, AvatarName>>?> { null }

/** Session-scoped callback provided by `Root` to request uncached resident names for inline SLURL tokens. */
val LocalRequestAgentNames = staticCompositionLocalOf<((Collection<UUID>) -> Unit)?> { null }

data class CachedLinkifiedMessage(
    val annotatedString: AnnotatedString,
    val links: List<DetectedInlineLink>,
    val hasKeywordMatches: Boolean,
)

/**
 * Shared Compose text renderer that linkifies SLURLs, `secondlife:///app/` URIs, `hop://` links,
 * and `http(s)://` URLs inline using [AnnotatedString] and [LinkAnnotation.Clickable].
 *
 * Caches parsed spans with `remember(messageId, rawText, linkColor)` to avoid regex work during
 * `LazyColumn` scrolling and exposes a long-press / accessibility context menu for copying the
 * full message or individual detected links to the system clipboard.
 */
@Composable
fun LinkifiedMessageText(
    messageId: Any,
    rawText: String,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = Color.Unspecified,
    linkColor: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
    avatarNames: Map<UUID, AvatarName>? = null,
    onRequestAgentNames: ((Collection<UUID>) -> Unit)? = null,
    keywordMatcher: KeywordAlertMatcher? = null,
    keywordScope: KeywordAlertScope? = null,
    keywordHighlightColor: Color = MaterialTheme.colorScheme.secondary,
    keywordAlertStyle: ResolvedKeywordAlertStyle? = null,
    ignoreKeywordScope: Boolean = false,
    searchQuery: String = "",
    activeSearchOccurrenceIndex: Int? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    var menuExpanded by remember { mutableStateOf(false) }

    val agentProfileFallback = viewerStringResource("uri_label_resident_profile", "Resident profile")
    val agentImFallback = viewerStringResource("uri_label_message_resident", "Message resident")
    val groupInfoFallback = viewerStringResource("uri_label_group_info", "Group info")
    val groupChatFallback = viewerStringResource("uri_label_group_chat", "Group chat")
    val parcelInfoFallback = viewerStringResource("uri_label_parcel_info", "Parcel info")
    val profileSuffix = viewerStringResource("uri_label_profile_suffix", "Profile")
    val groupSuffix = viewerStringResource("uri_label_group_suffix", "Group")
    val payResidentFallback = viewerStringResource("uri_label_pay_resident", "Pay resident")
    val offerTeleportFallback = viewerStringResource("uri_label_offer_teleport", "Offer teleport")
    val addFriendFallback = viewerStringResource("uri_label_add_friend", "Add friend")
    val removeFriendFallback = viewerStringResource("uri_label_remove_friend", "Remove friend")
    val blockResidentFallback = viewerStringResource("uri_label_block_resident", "Block resident")
    val unblockResidentFallback = viewerStringResource("uri_label_unblock_resident", "Unblock resident")
    val objectInfoFallback = viewerStringResource("uri_label_object_info", "Object info")
    val inventoryItemFallback = viewerStringResource("uri_label_inventory_item", "Inventory item")
    val experienceProfileFallback = viewerStringResource("uri_label_experience_profile", "Experience profile")
    val placeInfoFallback = viewerStringResource("uri_label_place_info", "Place info")
    val classifiedInfoFallback = viewerStringResource("uri_label_classified_info", "Classified")
    val eventInfoFallback = viewerStringResource("uri_label_event_info", "Event")
    val copyMenuA11yLabel = viewerStringResource("chat_link_open_copy_menu_a11y", "Open copy options")
    val linkMenuTriggerCd = viewerStringResource("chat_link_menu_trigger_cd", "Link actions")
    val keywordAlertStateA11y = viewerStringResource("chat_keyword_alert_state_a11y", "Keyword alert matched")
    val openLinkLabel = viewerStringResource("chat_link_open_link", "Open link")
    val copyLinkLabel = viewerStringResource("chat_link_copy_link", "Copy link")
    val copyMessageLabel = viewerStringResource("chat_link_copy_message", "Copy message")
    val clipboardLabelMessage = viewerStringResource("chat_link_clipboard_message_label", "Chat message")
    val clipboardLabelLink = viewerStringResource("chat_link_clipboard_link_label", "Link")
    val menuExpandedState = stringResource(
        if (menuExpanded) ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"),
    )

    val highContrast = LocalHighContrastEnabled.current
    val effectiveKeywordStyle =
        remember(keywordAlertStyle, keywordHighlightColor, cs.surfaceContainer, cs.onSurface, highContrast) {
            keywordAlertStyle ?: KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = keywordHighlightColor,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
                highContrast = highContrast,
            )
        }
    val searchHighlight = remember(
        cs.secondary,
        cs.onSecondary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        cs.surface,
        cs.surfaceContainerLow,
        cs.surfaceContainer,
        cs.surfaceContainerHigh,
        cs.onSurface,
        cs.onSurfaceVariant,
        highContrast,
    ) {
        cs.searchHighlightColors(highContrast = highContrast)
    }

    val detectedLinks =
        remember(messageId, rawText) {
            SlurlParser.extractInlineLinks(rawText)
        }
    val referencedAgentIds =
        remember(detectedLinks) {
            detectedLinks
                .mapNotNull { link ->
                    when (val action = link.action) {
                        is ViewerUriAction.Agent -> action.agentId
                        else -> null
                    }
                }.distinct()
        }
    val flowAvatarNames =
        if (avatarNames == null && referencedAgentIds.isNotEmpty()) {
            LocalAvatarNamesFlow.current?.collectAsStateWithLifecycle()?.value
        } else {
            null
        }
    val effectiveAvatarNames = avatarNames ?: flowAvatarNames.orEmpty()
    val effectiveRequestAgentNames = onRequestAgentNames ?: LocalRequestAgentNames.current
    val currentOnRequestAgentNames by rememberUpdatedState(effectiveRequestAgentNames)
    val currentResolveAgentName by rememberUpdatedState(resolveAgentName)
    LaunchedEffect(referencedAgentIds, effectiveAvatarNames.isNotEmpty()) {
        val requester = currentOnRequestAgentNames ?: return@LaunchedEffect
        if (referencedAgentIds.isEmpty()) return@LaunchedEffect
        val missing =
            referencedAgentIds.filter { id ->
                effectiveAvatarNames[id] == null && currentResolveAgentName?.invoke(id).isNullOrBlank()
            }
        if (missing.isNotEmpty()) {
            requester(missing)
        }
    }
    val resolvedAvatarNamesForMessage =
        remember(referencedAgentIds, effectiveAvatarNames) {
            if (referencedAgentIds.isEmpty() || effectiveAvatarNames.isEmpty()) {
                emptyMap()
            } else {
                buildMap {
                    for (id in referencedAgentIds) {
                        effectiveAvatarNames[id]?.let { put(id, it) }
                    }
                }
            }
        }
    val resolvedLegacyNamesForMessage =
        remember(referencedAgentIds, resolveAgentName, resolvedAvatarNamesForMessage) {
            if (referencedAgentIds.isEmpty() || resolveAgentName == null) {
                emptyMap()
            } else {
                buildMap {
                    for (id in referencedAgentIds) {
                        resolveAgentName(id)?.trim()?.takeIf { it.isNotEmpty() }?.let { put(id, it) }
                    }
                }
            }
        }

    val linkLabels =
        remember(
            agentProfileFallback,
            agentImFallback,
            groupInfoFallback,
            groupChatFallback,
            parcelInfoFallback,
            profileSuffix,
            groupSuffix,
            payResidentFallback,
            offerTeleportFallback,
            addFriendFallback,
            removeFriendFallback,
            blockResidentFallback,
            unblockResidentFallback,
            objectInfoFallback,
            inventoryItemFallback,
            experienceProfileFallback,
            placeInfoFallback,
            classifiedInfoFallback,
            eventInfoFallback,
        ) {
            InlineLinkLabelResources(
                agentProfileFallback = agentProfileFallback,
                agentImFallback = agentImFallback,
                groupInfoFallback = groupInfoFallback,
                groupChatFallback = groupChatFallback,
                parcelInfoFallback = parcelInfoFallback,
                profileSuffix = profileSuffix,
                groupSuffix = groupSuffix,
                payResidentFallback = payResidentFallback,
                offerTeleportFallback = offerTeleportFallback,
                addFriendFallback = addFriendFallback,
                removeFriendFallback = removeFriendFallback,
                blockResidentFallback = blockResidentFallback,
                unblockResidentFallback = unblockResidentFallback,
                objectInfoFallback = objectInfoFallback,
                inventoryItemFallback = inventoryItemFallback,
                experienceProfileFallback = experienceProfileFallback,
                placeInfoFallback = placeInfoFallback,
                classifiedInfoFallback = classifiedInfoFallback,
                eventInfoFallback = eventInfoFallback,
            )
        }

    val parsed =
        remember(
            messageId,
            rawText,
            detectedLinks,
            linkColor,
            resolvedAvatarNamesForMessage,
            resolvedLegacyNamesForMessage,
            linkLabels,
            keywordMatcher,
            keywordScope,
            effectiveKeywordStyle,
            ignoreKeywordScope,
            searchQuery,
            activeSearchOccurrenceIndex,
            searchHighlight,
        ) {
            val detected = detectedLinks
            val keywordStyle = SpanStyle(
                color = effectiveKeywordStyle.spanForeground,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
                background = effectiveKeywordStyle.spanBackground,
            )
            val softSearchStyle = SpanStyle(
                background = searchHighlight.inactiveBackground,
                color = searchHighlight.inactiveForeground,
            )
            val activeSearchStyle = SpanStyle(
                background = searchHighlight.activeBackground,
                color = searchHighlight.activeForeground,
                fontWeight = FontWeight.SemiBold,
            )
            var hasKeywordMatches = false
            val annotated =
                buildAnnotatedString {
                    fun appendSegmentWithKeywords(segment: String) {
                        if (segment.isEmpty()) return
                        val matches = when {
                            keywordMatcher == null -> emptyList()
                            ignoreKeywordScope -> keywordMatcher.findMatchesForPreview(segment)
                            keywordScope != null -> keywordMatcher.findMatches(segment, keywordScope)
                            else -> emptyList()
                        }
                        if (matches.isNotEmpty()) {
                            hasKeywordMatches = true
                        }
                        val baseOffset = length
                        append(segment)
                        for (span in matches) {
                            addStyle(
                                style = keywordStyle,
                                start = baseOffset + span.start,
                                end = baseOffset + span.end,
                            )
                        }
                    }

                    if (detected.isEmpty()) {
                        appendSegmentWithKeywords(rawText)
                    } else {
                        var cursor = 0
                        detected.forEachIndexed { index, link ->
                            if (link.start > cursor) {
                                appendSegmentWithKeywords(rawText.substring(cursor, link.start))
                            }
                            val displayText =
                                formatInlineLinkLabel(
                                    context = context,
                                    link = link,
                                    avatarNames = resolvedAvatarNamesForMessage,
                                    legacyAgentNames = resolvedLegacyNamesForMessage,
                                    resolveGroupName = resolveGroupName,
                                    labels = linkLabels,
                                )
                            val spanStart = length
                            append(displayText)
                            val spanEnd = length
                            addLink(
                                clickable =
                                LinkAnnotation.Clickable(
                                    tag = "viewer_uri_$index",
                                    styles =
                                    TextLinkStyles(
                                        style =
                                        SpanStyle(
                                            color = linkColor,
                                            textDecoration = TextDecoration.Underline,
                                        ),
                                    ),
                                    linkInteractionListener = {
                                        currentOnLinkClick(link.rawUri)
                                    },
                                ),
                                start = spanStart,
                                end = spanEnd,
                            )
                            cursor = link.end
                        }
                        if (cursor < rawText.length) {
                            appendSegmentWithKeywords(rawText.substring(cursor))
                        }
                    }
                    if (searchQuery.isNotBlank()) {
                        val renderedText = toAnnotatedString().text
                        findCaseInsensitiveRanges(renderedText, searchQuery).forEachIndexed { occurrence, range ->
                            addStyle(
                                style = if (occurrence == activeSearchOccurrenceIndex) activeSearchStyle else softSearchStyle,
                                start = range.first,
                                end = range.last + 1,
                            )
                        }
                    }
                }
            CachedLinkifiedMessage(
                annotatedString = annotated,
                links = detected,
                hasKeywordMatches = hasKeywordMatches,
            )
        }

    val currentPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)

    Box(
        modifier =
        modifier
            .pointerInput(messageId, rawText) {
                detectTapGestures(
                    onLongPress = {
                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        menuExpanded = true
                    },
                )
            }.semantics {
                if (parsed.hasKeywordMatches) {
                    stateDescription = keywordAlertStateA11y
                }
                customActions =
                    listOf(
                        audioCustomAccessibilityAction(
                            label = copyMenuA11yLabel,
                            performUiAudio = { currentPerformUiAudio(it) },
                        ) {
                            menuExpanded = true
                            true
                        },
                    )
            },
    ) {
        if (parsed.links.isEmpty()) {
            Text(
                text = parsed.annotatedString,
                style = style,
                color = color,
                maxLines = maxLines,
                overflow = overflow,
                modifier = Modifier
                    .onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (
                                event.key == Key.DirectionCenter ||
                                    event.key == Key.Enter ||
                                    event.key == Key.NumPadEnter ||
                                    event.key == Key.Spacebar ||
                                    event.key == Key.Menu
                                )
                        ) {
                            currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                            menuExpanded = true
                            true
                        } else {
                            false
                        }
                    }
                    .linkpointFocusable(),
            )
        } else {
            Row(
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = parsed.annotatedString,
                    style = style,
                    color = color,
                    maxLines = maxLines,
                    overflow = overflow,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ThemedIconButton(
                    onClick = { menuExpanded = true },
                    stateDescription = menuExpandedState,
                    modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("chat_link_menu_trigger"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.LinkSlurl,
                        contentDescription = linkMenuTriggerCd,
                        tint = linkColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.testTag("chat_link_copy_menu"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            if (parsed.links.size == 1) {
                val singleLink = parsed.links[0]
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = openLinkLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        currentOnLinkClick(singleLink.rawUri)
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("chat_open_link_action"),
                )
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = copyLinkLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.LinkSlurl,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        copyTextToClipboard(context, clipboardLabelLink, singleLink.rawUri)
                        menuExpanded = false
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("chat_copy_link_action"),
                )
            } else if (parsed.links.size > 1) {
                parsed.links.forEachIndexed { idx, link ->
                    val shortTarget =
                        link.rawUri
                            .removePrefix("https://")
                            .removePrefix("http://")
                            .take(28)
                    val openLabel = viewerStringResource("chat_link_open_specific_link", "Open link: %1\$s", shortTarget)
                    val copyLabel = viewerStringResource("chat_link_copy_specific_link", "Copy link: %1\$s", shortTarget)
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                text = openLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.OpenExternal,
                                contentDescription = null,
                                tint = contentCs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            currentOnLinkClick(link.rawUri)
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("chat_open_link_action_$idx"),
                    )
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                text = copyLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.LinkSlurl,
                                contentDescription = null,
                                tint = contentCs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            copyTextToClipboard(context, clipboardLabelLink, link.rawUri)
                            menuExpanded = false
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("chat_copy_link_action_$idx"),
                    )
                }
            }
            ThemedDropdownMenuItem(
                text = {
                    Text(
                        text = copyMessageLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                onClick = {
                    copyTextToClipboard(context, clipboardLabelMessage, rawText)
                    menuExpanded = false
                },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_copy_message_action"),
            )
        }
    }
}

private data class InlineLinkLabelResources(
    val agentProfileFallback: String,
    val agentImFallback: String,
    val groupInfoFallback: String,
    val groupChatFallback: String,
    val parcelInfoFallback: String,
    val profileSuffix: String,
    val groupSuffix: String,
    val payResidentFallback: String,
    val offerTeleportFallback: String,
    val addFriendFallback: String,
    val removeFriendFallback: String,
    val blockResidentFallback: String,
    val unblockResidentFallback: String,
    val objectInfoFallback: String,
    val inventoryItemFallback: String,
    val experienceProfileFallback: String,
    val placeInfoFallback: String,
    val classifiedInfoFallback: String,
    val eventInfoFallback: String,
)

private fun formatInlineLinkLabel(
    context: Context,
    link: DetectedInlineLink,
    avatarNames: Map<UUID, AvatarName>,
    legacyAgentNames: Map<UUID, String>,
    resolveGroupName: ((UUID) -> String?)?,
    labels: InlineLinkLabelResources,
): String {
    link.customLabel?.takeIf { it.isNotBlank() }?.let { return it }
    return when (val action = link.action) {
        is ViewerUriAction.Agent -> {
            val avatar = avatarNames[action.agentId]
            val legacyName = legacyAgentNames[action.agentId]
            val preferredName =
                avatar?.format(DisplayNameFormat.DISPLAY_NAME_ONLY)?.takeIf { it.isNotBlank() }
                    ?: legacyName
            when (action.verb) {
                ViewerAgentVerb.COMPLETE_NAME ->
                    avatar?.format(DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME)?.takeIf { it.isNotBlank() }
                        ?: legacyName
                        ?: labels.agentProfileFallback

                ViewerAgentVerb.DISPLAY_NAME ->
                    preferredName ?: labels.agentProfileFallback

                ViewerAgentVerb.LEGACY_NAME ->
                    avatar?.format(DisplayNameFormat.LEGACY_ONLY)?.takeIf { it.isNotBlank() }
                        ?: legacyName
                        ?: labels.agentProfileFallback

                ViewerAgentVerb.USERNAME ->
                    avatar?.canonicalUsername?.takeIf { it.isNotBlank() }
                        ?: legacyName
                        ?: labels.agentProfileFallback

                ViewerAgentVerb.MENTION ->
                    if (preferredName != null) "@$preferredName" else labels.agentProfileFallback

                ViewerAgentVerb.PAY ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_pay_resident_named", "Pay %1\$s"), preferredName)
                    } else {
                        labels.payResidentFallback
                    }

                ViewerAgentVerb.OFFER_TELEPORT ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_offer_teleport_named", "Offer teleport to %1\$s"), preferredName)
                    } else {
                        labels.offerTeleportFallback
                    }

                ViewerAgentVerb.REQUEST_FRIEND ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_add_friend_named", "Add %1\$s as friend"), preferredName)
                    } else {
                        labels.addFriendFallback
                    }

                ViewerAgentVerb.REMOVE_FRIEND ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_remove_friend_named", "Remove %1\$s from friends"), preferredName)
                    } else {
                        labels.removeFriendFallback
                    }

                ViewerAgentVerb.MUTE ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_block_resident_named", "Block %1\$s"), preferredName)
                    } else {
                        labels.blockResidentFallback
                    }

                ViewerAgentVerb.UNMUTE ->
                    if (preferredName != null) {
                        context.getString(ViewerResourceBridge.stringResByName("uri_label_unblock_resident_named", "Unblock %1\$s"), preferredName)
                    } else {
                        labels.unblockResidentFallback
                    }

                ViewerAgentVerb.IM ->
                    if (preferredName != null) {
                        "$preferredName (${labels.profileSuffix})"
                    } else {
                        labels.agentImFallback
                    }

                ViewerAgentVerb.ABOUT, ViewerAgentVerb.INSPECT ->
                    if (preferredName != null) {
                        "$preferredName (${labels.profileSuffix})"
                    } else {
                        labels.agentProfileFallback
                    }
            }
        }

        is ViewerUriAction.Group -> {
            val cachedName = resolveGroupName?.invoke(action.groupId)?.trim()?.takeIf { it.isNotEmpty() }
            if (cachedName != null) {
                "$cachedName (${labels.groupSuffix})"
            } else {
                when (action.verb) {
                    ViewerGroupVerb.CHAT -> labels.groupChatFallback
                    ViewerGroupVerb.ABOUT, ViewerGroupVerb.INSPECT -> labels.groupInfoFallback
                }
            }
        }

        is ViewerUriAction.Parcel -> labels.parcelInfoFallback

        is ViewerUriAction.Place -> labels.placeInfoFallback

        is ViewerUriAction.ObjectIm -> action.name.ifBlank { labels.objectInfoFallback }

        is ViewerUriAction.Inventory -> labels.inventoryItemFallback

        is ViewerUriAction.Experience -> labels.experienceProfileFallback

        is ViewerUriAction.Region -> action.destination.region

        is ViewerUriAction.Classified -> labels.classifiedInfoFallback

        is ViewerUriAction.Event -> labels.eventInfoFallback

        is ViewerUriAction.SpatialPinPack -> action.packTitle?.takeIf { it.isNotBlank() }
            ?: action.pins.firstOrNull()?.title?.takeIf { it.isNotBlank() }
            ?: link.rawUri

        is ViewerUriAction.Teleport,
        is ViewerUriAction.WorldMap,
        is ViewerUriAction.Chat,
        is ViewerUriAction.UnsupportedAppCommand,
        is ViewerUriAction.WebUrl,
        -> link.rawUri
    }
}

private fun copyTextToClipboard(
    context: Context,
    label: String,
    text: String,
) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
