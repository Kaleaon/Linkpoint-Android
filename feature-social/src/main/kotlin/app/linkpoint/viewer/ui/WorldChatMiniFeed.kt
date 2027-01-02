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
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveChamferCutSize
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
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberTranscriptAutoScrollState
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import java.util.UUID
import app.linkpoint.feature.social.R as SocialR

fun formatWorldChatMiniFeedLine(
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
        systemNoticeLabel = labels.systemSender,
    )
    val senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(
        fromName = displaySender,
        outgoing = entry.outgoing,
        labels = labels,
    )
    val rawBody = translatedBody ?: AccessibleControlsDefaults.formatChatBodyText(
        entry = entry,
        labels = labels,
        hideNames = hideNames,
        residentFallback = anonymousResidentLabel,
    )
    val needsLegacySystemRedaction = entry.kind == ChatKind.SYSTEM && hideNames &&
        (entry.systemReason == null || entry.systemReason is app.linkpoint.core.model.SystemChatReason.RawServerNotice)
    val body = if (needsLegacySystemRedaction) {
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

/**
 * Contrast-verified Pip-Boy chrome and text colors for [WorldChatMiniFeed] over worst-case 3D
 * viewport backdrops (`#000000`, `#FFFFFF`, and [ColorScheme.surface]).
 */
@Immutable
data class WorldChatMiniFeedPipBoyColors(
    val containerColor: Color,
    val headerSurface: Color,
    val bracketColor: Color,
    val sectionDivider: Color,
    val headerTextColor: Color,
    val emptyStateTextColor: Color,
    val outgoingSenderColor: Color,
    val incomingSenderColor: Color,
    val bodyTextColor: Color,
    val translationCaptionColor: Color,
    val drawerBackdropEnvelope: List<Color>,
    val headerBackdropEnvelope: List<Color>,
)

/**
 * Computes the worst-case opaque backdrop envelope for a translucent [WorldChatMiniFeed] drawer or
 * header surface over a 3D viewport by compositing [surfaceColor] over [ColorContrast.BLACK],
 * [ColorContrast.WHITE], and opaque [fallbackSurface].
 */
fun resolveWorldChatMiniFeedBackdropEnvelope(
    surfaceColor: Color,
    fallbackSurface: Color,
): List<Color> {
    val opaqueFallback = fallbackSurface.copy(alpha = 1f)
    if (surfaceColor == Color.Transparent) {
        return listOf(ColorContrast.BLACK, ColorContrast.WHITE, opaqueFallback)
    }
    if (surfaceColor.alpha >= 1f) {
        return listOf(surfaceColor.copy(alpha = 1f))
    }
    return listOf(
        ColorContrast.compositeOver(surfaceColor, ColorContrast.BLACK),
        ColorContrast.compositeOver(surfaceColor, ColorContrast.WHITE),
        ColorContrast.compositeOver(surfaceColor, opaqueFallback),
    )
}

/**
 * Resolves the Pip-Boy bracket accent color for [WorldChatMiniFeed], starting from
 * [resolvePipBoyTacticalAccentColor] and clamping against the worst-case 3D backdrop envelope
 * when [containerColor] is translucent.
 */
fun resolveWorldChatMiniFeedPipBoyBracketColor(
    accentColor: Color,
    containerColor: Color,
    fallbackSurface: Color,
    highContrast: Boolean,
): Color {
    val effectiveContainer = if (highContrast && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    val baseAccent = resolvePipBoyTacticalAccentColor(
        accentColor = accentColor,
        surfaceBackground = effectiveContainer,
        highContrast = highContrast,
    )
    if (effectiveContainer.alpha >= 1f) return baseAccent
    val envelope = resolveWorldChatMiniFeedBackdropEnvelope(
        surfaceColor = effectiveContainer,
        fallbackSurface = fallbackSurface,
    )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = baseAccent,
        backgrounds = envelope,
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
}

/**
 * Resolves all Pip-Boy chrome, divider, and text colors for [WorldChatMiniFeed] against worst-case
 * 3D viewport backdrops (`#000000`, `#FFFFFF`, and [ColorScheme.surface]). Preserves the Pip-Boy
 * phosphor palette identity whenever colors already satisfy [ColorContrast.textFloor] or
 * [ColorContrast.chromeFloor], and collapses translucent surfaces to opaque in High Contrast mode
 * so every palette meets `7.0:1` over bright and dark 3D scenes.
 */
fun resolveWorldChatMiniFeedPipBoyColors(
    colorScheme: ColorScheme,
    isLight: Boolean,
    trackOutline: Color,
    containerColor: Color,
    headerSurface: Color,
    highContrast: Boolean,
): WorldChatMiniFeedPipBoyColors {
    val effectiveContainer = if (highContrast && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    val effectiveHeader = if (highContrast && headerSurface != Color.Transparent) {
        headerSurface.copy(alpha = 1f)
    } else {
        headerSurface
    }
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = colorScheme,
        isLight = isLight,
        trackOutline = trackOutline,
        highContrast = highContrast,
    )
    val drawerEnvelope = resolveWorldChatMiniFeedBackdropEnvelope(
        surfaceColor = effectiveContainer,
        fallbackSurface = colorScheme.surface,
    )
    val headerEnvelope = resolveWorldChatMiniFeedBackdropEnvelope(
        surfaceColor = effectiveHeader,
        fallbackSurface = colorScheme.surface,
    )
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val bracketColor = resolveWorldChatMiniFeedPipBoyBracketColor(
        accentColor = colorScheme.primary,
        containerColor = effectiveContainer,
        fallbackSurface = colorScheme.surface,
        highContrast = highContrast,
    )
    val sectionDivider = ColorContrast.ensureMinContrastAgainstAll(
        fg = contrastTokens.sectionDivider,
        backgrounds = drawerEnvelope,
        minRatio = chromeFloor,
    )

    return WorldChatMiniFeedPipBoyColors(
        containerColor = effectiveContainer,
        headerSurface = effectiveHeader,
        bracketColor = bracketColor,
        sectionDivider = sectionDivider,
        headerTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = headerEnvelope,
            minRatio = textFloor,
        ),
        emptyStateTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = drawerEnvelope,
            minRatio = textFloor,
        ),
        outgoingSenderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = drawerEnvelope,
            minRatio = textFloor,
        ),
        incomingSenderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = drawerEnvelope,
            minRatio = textFloor,
        ),
        bodyTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = drawerEnvelope,
            minRatio = textFloor,
        ),
        translationCaptionColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = drawerEnvelope,
            minRatio = textFloor,
        ),
        drawerBackdropEnvelope = drawerEnvelope,
        headerBackdropEnvelope = headerEnvelope,
    )
}

/**
 * Resolves an optional custom ARGB chat text color against the worst-case [backdropEnvelope] at
 * [ColorContrast.textFloor] (`4.5:1` standard, `7.0:1` High Contrast). Returns `null` when
 * [colorArgb] is `null` or invalid.
 */
fun resolveWorldChatMiniFeedPipBoyCustomTextColor(
    colorArgb: Long?,
    backdropEnvelope: List<Color>,
    highContrast: Boolean,
): Color? {
    val sanitized = ChatDisplayPrefs.sanitizeColorArgb(colorArgb) ?: return null
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = Color(sanitized),
        backgrounds = backdropEnvelope,
        minRatio = ColorContrast.textFloor(highContrast),
    )
}

@Composable
fun WorldChatMiniFeed(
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
    sourceFilter: LocalChatSourceFilter = LocalChatSourceFilter.ALL,
    onResetSourceFilter: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val pack = LocalLinkpointLayout.current
    val highContrast = LocalHighContrastEnabled.current
    val effectiveHighContrast = highContrast || look.highContrast
    val dyslexiaReadingModeEnabled = LocalDyslexiaReadingModeEnabled.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val pipBoyMonoFont = if (isPipBoy && !dyslexiaReadingModeEnabled) look.monoFontFamily else null
    val chatAnnounceLabels = chatAnnouncementLabels()
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))
    val visibleLines = remember(lines, sourceFilter) {
        if (sourceFilter == LocalChatSourceFilter.ALL) {
            lines
        } else {
            lines.filter { sourceFilter.matchesChatEntry(it) }
        }
    }
    val hiddenCount = (lines.size - visibleLines.size).coerceAtLeast(0)
    val listState = rememberLazyListState()
    val scrollItems = remember(visibleLines) {
        visibleLines.map { TranscriptScrollItem(id = it.id, isOutgoing = it.outgoing) }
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
                highContrast = effectiveHighContrast,
            )
            Modifier.stargateTacticalFrame(
                borderColor = tactical.border,
                chevronColor = tactical.chevronActive,
                chamferSize = resolveChamferCutSize(pack, ChamferSurfaceRole.FEED),
                showChevronNotches = false,
                highContrast = effectiveHighContrast,
            )
        }

        NavChrome.CYBERPUNK -> {
            Modifier.cyberpunkTacticalFrameForSurface(
                accentColor = cs.primary,
                containerColor = containerColor,
                colorScheme = cs,
                cutSize = resolveChamferCutSize(pack, ChamferSurfaceRole.FEED),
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

        NavChrome.PIP_BOY -> {
            val bracketColor = resolveWorldChatMiniFeedPipBoyBracketColor(
                accentColor = cs.primary,
                containerColor = containerColor,
                fallbackSurface = cs.surface,
                highContrast = effectiveHighContrast,
            )
            Modifier.pipBoyCornerBrackets(
                color = bracketColor,
            )
        }

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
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
    val effectiveContainerColor = if (isPipBoy && effectiveHighContrast && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = shape,
        containerColor = effectiveContainerColor,
        contentColor = cs.onSurface,
        border = border,
        useDefaultBorder = false,
        modifier = Modifier
            .fillMaxWidth()
            .then(frameModifier)
            .testTag("world_chat_feed"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val rawHeaderSurface = contentCs.hudOverlaySurface(look, glassEnabled = glassEnabled)
        val pipBoyColors = if (isPipBoy) {
            remember(contentCs, lp.isLight, lp.trackOutline, effectiveContainerColor, rawHeaderSurface, effectiveHighContrast) {
                resolveWorldChatMiniFeedPipBoyColors(
                    colorScheme = contentCs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    containerColor = effectiveContainerColor,
                    headerSurface = rawHeaderSurface,
                    highContrast = effectiveHighContrast,
                )
            }
        } else {
            null
        }
        val headerSurface = pipBoyColors?.headerSurface ?: rawHeaderSurface
        val headerLabelStyle = if (pipBoyMonoFont != null) {
            MaterialTheme.typography.labelMedium.copy(fontFamily = pipBoyMonoFont)
        } else {
            MaterialTheme.typography.labelMedium
        }
        val emptyStateStyle = if (pipBoyMonoFont != null) {
            MaterialTheme.typography.bodySmall.copy(fontFamily = pipBoyMonoFont)
        } else {
            MaterialTheme.typography.bodySmall
        }
        val senderLabelStyle = if (pipBoyMonoFont != null) {
            MaterialTheme.typography.labelMedium.copy(fontFamily = pipBoyMonoFont)
        } else {
            MaterialTheme.typography.labelMedium
        }
        val baseBodyStyle = if (isPipBoy) {
            MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily)
        } else {
            MaterialTheme.typography.bodySmall
        }
        val translationCaptionStyle = if (pipBoyMonoFont != null) {
            MaterialTheme.typography.labelSmall.copy(fontFamily = pipBoyMonoFont)
        } else {
            MaterialTheme.typography.labelSmall
        }
        Column(Modifier.fillMaxWidth()) {
            AdaptiveCompactEntityHeader(
                modifier = Modifier
                    .background(headerSurface)
                    .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
                title = {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_local_chat", "Local Chat")),
                        style = headerLabelStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = pipBoyColors?.headerTextColor ?: contentCs.primary,
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onOpenFullChat,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_chat_open_full"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_full_chat", "Full Chat")), style = headerLabelStyle)
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Action.OpenExternal,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                },
            )
            if (pipBoyColors != null) {
                ThemedHorizontalDivider(
                    color = pipBoyColors.sectionDivider,
                    style = ThemedDividerStyle.SINGLE,
                )
            } else {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }
            if (sourceFilter != LocalChatSourceFilter.ALL && (hiddenCount > 0 || lines.isEmpty())) {
                val filterLabel = when (sourceFilter) {
                    LocalChatSourceFilter.ALL -> stringResource(SocialR.string.social_chat_source_filter_all)
                    LocalChatSourceFilter.RESIDENTS -> stringResource(SocialR.string.social_chat_source_filter_residents)
                    LocalChatSourceFilter.OBJECTS -> stringResource(SocialR.string.social_chat_source_filter_objects)
                }
                val indicatorMessage = when {
                    hiddenCount > 0 && sourceFilter == LocalChatSourceFilter.RESIDENTS -> pluralStringResource(
                        SocialR.plurals.social_chat_hidden_object_messages,
                        hiddenCount,
                        hiddenCount,
                    )

                    hiddenCount > 0 -> pluralStringResource(
                        SocialR.plurals.social_chat_hidden_other_messages,
                        hiddenCount,
                        hiddenCount,
                    )

                    else -> stringResource(SocialR.string.social_chat_source_filter_active_label, filterLabel)
                }
                val showAllLabel = stringResource(SocialR.string.social_chat_source_filter_show_all)
                val indicatorContainerColor = pipBoyColors?.headerSurface ?: contentCs.surfaceContainerHigh
                val indicatorTextColor = pipBoyColors?.emptyStateTextColor ?: contentCs.onSurfaceVariant
                val indicatorActionColor = pipBoyColors?.headerTextColor ?: contentCs.primary
                val indicatorCd = if (onResetSourceFilter != null) {
                    "$indicatorMessage · $showAllLabel"
                } else {
                    indicatorMessage
                }
                if (onResetSourceFilter != null) {
                    ThemedSurface(
                        onClick = onResetSourceFilter,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = indicatorContainerColor,
                        contentColor = indicatorTextColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            )
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(look.badgeShape)
                            .semantics(mergeDescendants = true) {
                                role = Role.Button
                                contentDescription = indicatorCd
                            }
                            .testTag("world_chat_source_filter_indicator"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.listSpacing,
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = indicatorMessage,
                                style = emptyStateStyle,
                                color = indicatorTextColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(
                                text = showAllLabel,
                                style = headerLabelStyle,
                                fontWeight = FontWeight.SemiBold,
                                color = indicatorActionColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Text(
                        text = indicatorMessage,
                        style = emptyStateStyle,
                        color = indicatorTextColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = LocalLinkpointDensity.current.screenPadding,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            )
                            .testTag("world_chat_source_filter_indicator"),
                    )
                }
            }
            if (visibleLines.isEmpty()) {
                val emptyText = if (lines.isEmpty()) {
                    stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_no_nearby_chat_yet", "No nearby chat yet."))
                } else {
                    stringResource(SocialR.string.social_chat_source_filter_empty)
                }
                Text(
                    text = emptyText,
                    style = emptyStateStyle,
                    color = pipBoyColors?.emptyStateTextColor ?: contentCs.onSurfaceVariant,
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
                        items(visibleLines, key = { it.id }) { entry ->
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
                            val sourceColor = if (chatTextColors.isNotEmpty()) {
                                val customArgb = chatTextColors[entry.chatColorSource(friendIds)]
                                if (pipBoyColors != null) {
                                    resolveWorldChatMiniFeedPipBoyCustomTextColor(
                                        colorArgb = customArgb,
                                        backdropEnvelope = pipBoyColors.drawerBackdropEnvelope,
                                        highContrast = effectiveHighContrast,
                                    )
                                } else {
                                    val effectiveFeedSurface = when {
                                        containerColor == Color.Transparent -> contentCs.surface
                                        containerColor.alpha < 1f -> ColorContrast.compositeOver(containerColor, contentCs.surface)
                                        else -> containerColor
                                    }
                                    resolveContrastSafeChatTextColor(
                                        colorArgb = customArgb,
                                        surface = effectiveFeedSurface,
                                        highContrast = highContrast,
                                    )
                                }
                            } else {
                                null
                            }
                            val defaultSenderColor = when {
                                pipBoyColors != null && entry.outgoing -> pipBoyColors.outgoingSenderColor
                                pipBoyColors != null -> pipBoyColors.incomingSenderColor
                                entry.outgoing -> contentCs.primary
                                else -> contentCs.tertiary
                            }
                            val defaultBodyColor = pipBoyColors?.bodyTextColor ?: contentCs.onSurface
                            val translationColor = pipBoyColors?.translationCaptionColor ?: contentCs.onSurfaceVariant
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Text(
                                    text = "$sender:",
                                    style = senderLabelStyle,
                                    fontWeight = FontWeight.Bold,
                                    color = sourceColor ?: defaultSenderColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 120.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    val entryBodyStyle = baseBodyStyle.scaledBy(
                                        chatFontSize = chatFontSize,
                                        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
                                        dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                    ).let { scaledStyle ->
                                        if (entry.kind == ChatKind.LOCAL) {
                                            scaledStyle.withChatRangeTypography(
                                                chatType = entry.chatType,
                                                channel = TranscriptChatChannel.LOCAL,
                                                isSystem = false,
                                                dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                            )
                                        } else {
                                            scaledStyle
                                        }
                                    }
                                    LinkifiedMessageText(
                                        messageId = entry.id,
                                        rawText = displayBody,
                                        onLinkClick = { uri -> onLinkClick(uri, sender) },
                                        avatarNames = if (hideNames) emptyMap() else null,
                                        onRequestAgentNames = if (hideNames) ({}) else null,
                                        modifier = Modifier.fillMaxWidth(),
                                        style = entryBodyStyle,
                                        color = sourceColor ?: defaultBodyColor,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (translatedActive) {
                                        Text(
                                            text = stringResource(
                                                ViewerResourceBridge.stringResByName("social_chat_translated_from", "Translated from %1\$s"),
                                                SupportedTranslationLanguages.displayNameFor(translationState.sourceLanguage),
                                            ),
                                            style = translationCaptionStyle,
                                            color = translationColor,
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
