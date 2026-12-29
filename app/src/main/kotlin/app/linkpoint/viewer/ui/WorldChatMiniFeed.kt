package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementLabels
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptJumpToBottomPill
import app.linkpoint.viewer.ui.components.TranscriptScrollItem
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.rememberTranscriptAutoScrollState
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import java.util.UUID

internal fun formatWorldChatMiniFeedLine(
    entry: ChatEntry,
    translatedBody: String? = null,
    labels: ChatAnnouncementLabels = ChatAnnouncementLabels(),
    hideNames: Boolean = false,
    selfId: UUID? = null,
    anonymousResidentLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): Pair<String, String> {
    val displaySender = NearbyChatNamePolicy.displayChatEntrySender(
        entry = entry,
        selfId = selfId,
        canShowNames = !hideNames,
        localizedFallback = anonymousResidentLabel,
        systemNoticeLabel = labels.systemNotice,
    )
    val senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(
        fromName = displaySender,
        outgoing = entry.outgoing,
        labels = labels,
    )
    val rawBody = translatedBody ?: AccessibleControlsDefaults.formatChatBodyText(entry, labels)
    val body = if (entry.kind == ChatKind.SYSTEM && hideNames) {
        PrivacyShieldPolicy.redactSystemChatText(
            rawText = rawBody,
            hideNames = true,
            residentFallback = anonymousResidentLabel,
        )
    } else {
        rawBody
    }
    return senderHeader to body
}

@Composable
internal fun WorldChatMiniFeed(
    lines: List<ChatEntry>,
    translationStates: Map<Long, MessageTranslationState>,
    containerColor: Color,
    border: BorderStroke?,
    shape: Shape,
    onOpenFullChat: () -> Unit,
    onLinkClick: (uri: String, sender: String) -> Unit,
    chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    chatTextColors: Map<ChatColorSource, Long> = emptyMap(),
    friendIds: Set<UUID> = emptySet(),
    hideNames: Boolean = LocalDisplayPrivacyPolicy.current.hideNames,
    selfId: UUID? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pack = LocalLinkpointLayout.current
    val highContrast = LocalHighContrastEnabled.current
    val chatAnnounceLabels = chatAnnouncementLabels()
    val anonymousResidentLabel = stringResource(R.string.system_dialog_anonymous_resident)
    val listState = rememberLazyListState()
    val scrollItems = remember(lines) {
        lines.map { TranscriptScrollItem(id = it.id, isOutgoing = it.outgoing) }
    }
    val autoScroll = rememberTranscriptAutoScrollState(
        listState = listState,
        items = scrollItems,
        animateScroll = false,
    )
    val frameModifier = when (pack.navChrome) {
        NavChrome.STARGATE_COMMAND -> {
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = containerColor,
            )
            Modifier.stargateTacticalFrame(
                borderColor = tactical.border,
                chevronColor = tactical.chevronActive,
                chamferSize = pack.cornerMedium.coerceAtLeast(6.dp),
                showChevronNotches = false,
            )
        }

        NavChrome.CYBERPUNK -> {
            Modifier.cyberpunkTacticalFrameForSurface(
                accentColor = cs.primary,
                containerColor = containerColor,
                colorScheme = cs,
                cutSize = pack.cornerMedium.coerceAtLeast(6.dp),
                showTopEdgeTicks = false,
                highContrast = look.highContrast,
            )
        }

        NavChrome.LEFT_RAIL -> {
            Modifier.artDecoSteppedFrame(
                fallbackAccent = look.inputUnfocusedBorder,
                isFocused = false,
                surfaceBackground = containerColor,
            )
        }

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.SKEUOMORPH,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        -> Modifier
    }
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = shape,
        containerColor = containerColor,
        contentColor = cs.onSurface,
        border = border,
        useDefaultBorder = false,
        modifier = Modifier
            .fillMaxWidth()
            .then(frameModifier)
            .testTag("world_chat_feed"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(contentCs.hudOverlaySurface(look, glassEnabled = LocalGlassEffectsEnabled.current))
                    .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.world_world_chat_bar_local_chat),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.primary,
                )
                ThemedButton(
                    onClick = onOpenFullChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_chat_open_full"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.world_world_chat_bar_full_chat), style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            if (lines.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_world_chat_bar_no_nearby_chat_yet),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.screenPadding,
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                )
            } else {
                Box(Modifier.fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 144.dp)
                            .padding(
                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            ),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        items(lines, key = { it.id }) { entry ->
                            val translationState = translationStates[entry.id]
                            val translatedActive = translationState is MessageTranslationState.Translated &&
                                !translationState.showingOriginal
                            val (sender, displayBody) = formatWorldChatMiniFeedLine(
                                entry = entry,
                                translatedBody = if (translatedActive) translationState.translatedText else null,
                                labels = chatAnnounceLabels,
                                hideNames = hideNames,
                                selfId = selfId,
                                anonymousResidentLabel = anonymousResidentLabel,
                            )
                            val effectiveFeedSurface = when {
                                containerColor == Color.Transparent -> contentCs.surface
                                containerColor.alpha < 1f -> ColorContrast.compositeOver(containerColor, contentCs.surface)
                                else -> containerColor
                            }
                            val sourceColor = if (chatTextColors.isNotEmpty()) {
                                resolveContrastSafeChatTextColor(
                                    colorArgb = chatTextColors[entry.chatColorSource(friendIds)],
                                    surface = effectiveFeedSurface,
                                    highContrast = highContrast,
                                )
                            } else {
                                null
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Text(
                                    text = "$sender:",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = sourceColor ?: if (entry.outgoing) contentCs.primary else contentCs.tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    LinkifiedMessageText(
                                        messageId = entry.id,
                                        rawText = displayBody,
                                        onLinkClick = { uri -> onLinkClick(uri, sender) },
                                        avatarNames = if (hideNames) emptyMap() else null,
                                        onRequestAgentNames = if (hideNames) ({}) else null,
                                        modifier = Modifier.fillMaxWidth(),
                                        style = MaterialTheme.typography.bodySmall.scaledBy(
                                            chatFontSize,
                                            dyslexiaReadingModeEnabled = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current,
                                        ),
                                        color = sourceColor ?: contentCs.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (translatedActive) {
                                        Text(
                                            text = stringResource(
                                                R.string.social_chat_translated_from,
                                                SupportedTranslationLanguages.displayNameFor(translationState.sourceLanguage),
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("world_chat_feed_translated_${entry.id}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    TranscriptJumpToBottomPill(
                        visible = autoScroll.showJumpPill,
                        unreadBelowCount = autoScroll.unreadBelowCount,
                        onClick = autoScroll.jumpToBottom,
                        compact = true,
                        testTag = "world_chat_jump_to_bottom_pill",
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                            ),
                    )
                }
            }
        }
    }
}
