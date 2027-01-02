package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.ChatAiCapabilityStatus
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestMention
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.core.chat.SmartReplySuggestion
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.chat.ChatIntelligenceFormatter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Collapsible, dismissible catch-up digest card shown above a chat transcript when unread messages
 * meet or exceed the configured threshold, or above retained threads in `PostDisconnectChatSheet`.
 */
@Composable
fun ChatCatchUpDigestCard(
    state: ChatDigestUiState,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onOpenSlurl: ((String) -> Unit)? = null,
    testTagPrefix: String = "chat_digest_card",
) {
    val density = LocalLinkpointLook.current.densityTokens
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val unreadCount = when (state) {
        is ChatDigestUiState.Loading -> state.unreadCount
        is ChatDigestUiState.Ready -> state.unreadCount
    }
    val expanded = (state as? ChatDigestUiState.Ready)?.expanded ?: true
    val tierLabel = when ((state as? ChatDigestUiState.Ready)?.digest?.tier) {
        ChatDigestTier.AICORE_GENAI -> stringResource(FeatureSocialR.string.chat_ai_tier_aicore)
        ChatDigestTier.EXTRACTIVE_FALLBACK -> stringResource(FeatureSocialR.string.chat_ai_tier_extractive)
        null -> stringResource(FeatureSocialR.string.chat_ai_digest_loading)
    }

    ResponsiveReadingChromeContainer(modifier = modifier) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = density.rowVerticalPadding / 2)
                .testTag(testTagPrefix),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.EffectsSparkle,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pluralStringResource(
                                FeatureSocialR.plurals.chat_ai_digest_header,
                                unreadCount,
                                unreadCount,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = tierLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${testTagPrefix}_tier"),
                        )
                    }
                    if (state is ChatDigestUiState.Ready) {
                        ThemedIconButton(
                            onClick = onToggleExpanded,
                            stateDescription = stringResource(
                                if (expanded) ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"),
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("${testTagPrefix}_toggle"),
                        ) {
                            Icon(
                                imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                                contentDescription = stringResource(
                                    if (expanded) FeatureSocialR.string.chat_ai_digest_collapse_cd else FeatureSocialR.string.chat_ai_digest_expand_cd,
                                ),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (onDismiss != null) {
                        ThemedIconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("${testTagPrefix}_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureSocialR.string.chat_ai_digest_dismiss_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                val motion = rememberEffectiveLinkpointMotion()
                AnimatedVisibility(
                    visible = state is ChatDigestUiState.Ready && expanded,
                    enter = motion.expandEnterTransition(),
                    exit = motion.shrinkExitTransition(),
                ) {
                    val ready = state as? ChatDigestUiState.Ready
                    if (ready != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = density.rowVerticalPadding / 2)
                                .testTag("${testTagPrefix}_body"),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                        ) {
                            val visibleBullets = if (privacyPolicy.requiresPrivateVisibility) {
                                ready.digest.bullets.filterNot { it is ChatDigestBullet.RawText }
                            } else {
                                ready.digest.bullets
                            }
                            val visibleSlurls = if (privacyPolicy.hideLocation) emptyList() else ready.digest.slurls
                            val effectiveOnOpenSlurl = if (privacyPolicy.hideLocation) null else onOpenSlurl
                            visibleBullets.forEachIndexed { index, bullet ->
                                val bulletText = formatDigestBullet(bullet)
                                Text(
                                    text = "• $bulletText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("${testTagPrefix}_bullet_$index"),
                                )
                            }
                            if (visibleSlurls.isNotEmpty() || ready.digest.mentions.isNotEmpty()) {
                                DigestInteractiveBadgesSection(
                                    ready = ready,
                                    cardExpanded = expanded,
                                    onOpenSlurl = effectiveOnOpenSlurl,
                                    testTagPrefix = testTagPrefix,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DigestInteractiveBadgesSection(
    ready: ChatDigestUiState.Ready,
    cardExpanded: Boolean,
    onOpenSlurl: ((String) -> Unit)?,
    testTagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val visibleSlurls = if (privacyPolicy.hideLocation) emptyList() else ready.digest.slurls
    val effectiveOnOpenSlurl = if (privacyPolicy.hideLocation) null else onOpenSlurl
    var showMentions by remember(ready.digest, cardExpanded) { mutableStateOf(false) }
    var showSlurls by remember(ready.digest, cardExpanded, privacyPolicy.hideLocation) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            if (ready.digest.mentions.isNotEmpty()) {
                ThemedChip(
                    selected = showMentions,
                    onClick = { showMentions = !showMentions },
                    label = {
                        Text(
                            text = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("chat_ai_digest_mentions_badge", "%1\$d mention", "%1\$d mentions"),
                                ready.digest.mentions.size,
                                ready.digest.mentions.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_mentions_chip"),
                )
            }
            if (visibleSlurls.isNotEmpty()) {
                ThemedChip(
                    selected = showSlurls,
                    onClick = { showSlurls = !showSlurls },
                    label = {
                        Text(
                            text = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("chat_ai_digest_slurls_badge", "%1\$d SLURL", "%1\$d SLURLs"),
                                visibleSlurls.size,
                                visibleSlurls.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_slurls_chip"),
                )
            }
        }

        if (showMentions && ready.digest.mentions.isNotEmpty()) {
            ThemedSurface(
                containerColor = cs.secondaryContainer,
                contentColor = cs.onSecondaryContainer,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagPrefix}_mentions_panel"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.chat_ai_digest_mentions_panel_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                    )
                    ready.digest.mentions.forEachIndexed { index, mention ->
                        Text(
                            text = formatDigestMention(mention),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSecondaryContainer,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("${testTagPrefix}_mention_$index"),
                        )
                    }
                }
            }
        }

        if (!privacyPolicy.hideLocation && showSlurls && visibleSlurls.isNotEmpty()) {
            ThemedSurface(
                containerColor = cs.tertiaryContainer,
                contentColor = cs.onTertiaryContainer,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagPrefix}_slurls_panel"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.chat_ai_digest_slurls_panel_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onTertiaryContainer,
                    )
                    val openSlurlLabel = stringResource(ViewerResourceBridge.stringResByName("chat_ai_digest_open_slurl_cd", "Open SLURL"))
                    visibleSlurls.forEachIndexed { index, slurl ->
                        val rowModifier = if (effectiveOnOpenSlurl != null) {
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedAudioClickable(
                                    drawBorder = false,
                                    onClickLabel = openSlurlLabel,
                                    role = Role.Button,
                                ) { effectiveOnOpenSlurl(slurl) }
                                .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                                .testTag("${testTagPrefix}_slurl_$index")
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                                .testTag("${testTagPrefix}_slurl_$index")
                        }
                        Row(
                            modifier = rowModifier,
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = slurl,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onTertiaryContainer,
                                textDecoration = if (effectiveOnOpenSlurl != null) TextDecoration.Underline else TextDecoration.None,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (effectiveOnOpenSlurl != null) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.OpenExternal,
                                    contentDescription = null,
                                    tint = cs.onTertiaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun activeComposeLocale(): Locale {
    val locales = LocalConfiguration.current.locales
    return if (!locales.isEmpty) {
        locales[0] ?: Locale.getDefault()
    } else {
        Locale.getDefault()
    }
}

@Composable
private fun formatDigestBullet(bullet: ChatDigestBullet): String {
    val locale = activeComposeLocale()
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val residentFallback = stringResource(ViewerResourceBridge.stringResByName("chat_ai_resident_fallback", "Resident"))
    val hiddenLocationLabel = stringResource(
        ViewerResourceBridge.stringResByName("shell_root_location_hidden", PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION),
    )
    fun isolatedSender(name: String?): String = if (privacyPolicy.hideNames) {
        residentFallback
    } else {
        name?.takeIf { it.isNotBlank() }
            ?.let { LocaleFormatters.isolateBidi(it, locale) }
            ?: residentFallback
    }
    fun isolatedSnippet(snippet: String): String = LocaleFormatters.isolateBidi(
        PrivacyShieldPolicy.redactSlurlsInText(
            rawText = snippet,
            hideLocation = privacyPolicy.hideLocation,
            hiddenLocationLabel = hiddenLocationLabel,
        ),
        locale,
    )

    return when (bullet) {
        is ChatDigestBullet.Mention -> stringResource(
            ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_mention", "Mention from %1\$s: %2\$s"),
            isolatedSender(bullet.senderName),
            isolatedSnippet(bullet.snippet),
        )

        is ChatDigestBullet.TeleportWithRegion -> if (privacyPolicy.hideLocation) {
            stringResource(
                ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_teleport", "TP/Location from %1\$s: %2\$s"),
                isolatedSender(bullet.senderName),
                isolatedSnippet(bullet.snippet),
            )
        } else {
            stringResource(
                ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_teleport_region", "Location/TP from %1\$s (%2\$s): %3\$s"),
                isolatedSender(bullet.senderName),
                LocaleFormatters.isolateBidi(bullet.regionHint, locale),
                isolatedSnippet(bullet.snippet),
            )
        }

        is ChatDigestBullet.Teleport -> stringResource(
            ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_teleport", "TP/Location from %1\$s: %2\$s"),
            isolatedSender(bullet.senderName),
            isolatedSnippet(bullet.snippet),
        )

        is ChatDigestBullet.Question -> stringResource(
            ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_question", "Question from %1\$s: %2\$s"),
            isolatedSender(bullet.senderName),
            isolatedSnippet(bullet.snippet),
        )

        is ChatDigestBullet.SpeakerTurn -> stringResource(
            ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_speaker_turn", "%1\$s: %2\$s"),
            isolatedSender(bullet.senderName),
            isolatedSnippet(bullet.snippet),
        )

        is ChatDigestBullet.RawText -> if (privacyPolicy.requiresPrivateVisibility) "" else bullet.text
    }
}

@Composable
private fun formatDigestMention(mention: ChatDigestMention): String {
    val locale = activeComposeLocale()
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val residentFallback = stringResource(ViewerResourceBridge.stringResByName("chat_ai_resident_fallback", "Resident"))
    val hiddenLocationLabel = stringResource(
        ViewerResourceBridge.stringResByName("shell_root_location_hidden", PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION),
    )
    val sender = if (privacyPolicy.hideNames) {
        residentFallback
    } else {
        mention.senderName
            ?.takeIf { it.isNotBlank() }
            ?.let { LocaleFormatters.isolateBidi(it, locale) }
            ?: residentFallback
    }
    val safeSnippet = PrivacyShieldPolicy.redactSlurlsInText(
        rawText = mention.snippet,
        hideLocation = privacyPolicy.hideLocation,
        hiddenLocationLabel = hiddenLocationLabel,
    )
    return stringResource(
        ViewerResourceBridge.stringResByName("chat_ai_digest_bullet_speaker_turn", "%1\$s: %2\$s"),
        sender,
        LocaleFormatters.isolateBidi(safeSnippet, locale),
    )
}

@Composable
private fun resolveSmartReplyLabel(suggestion: SmartReplySuggestion): String = when (suggestion) {
    is SmartReplySuggestion.Contextual -> stringResource(ChatIntelligenceFormatter.smartReplyResId(suggestion.key))
    is SmartReplySuggestion.FreeText -> suggestion.text
}

/**
 * Horizontal strip of up to 3 contextual smart-reply chips shown directly above `Composer`.
 */
@Composable
fun SmartReplyChipStrip(
    suggestions: List<SmartReplySuggestion>,
    onSelectSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (suggestions.isEmpty()) return
    val locale = activeComposeLocale()
    val resolvedSuggestions = buildList(capacity = suggestions.size.coerceAtMost(3)) {
        val seen = HashSet<String>(4)
        for (suggestion in suggestions) {
            val label = resolveSmartReplyLabel(suggestion).trim()
            if (label.isNotEmpty() && seen.add(label.lowercase(locale))) {
                val _ = add(label)
                if (size >= 3) break
            }
        }
    }
    if (resolvedSuggestions.isEmpty()) return
    ThemedFlowActionRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("chat_smart_reply_strip"),
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        resolvedSuggestions.forEachIndexed { index, suggestion ->
            ThemedActionChip(
                onClick = { onSelectSuggestion(suggestion) },
                label = {
                    Text(
                        text = suggestion,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("chat_smart_reply_chip_$index"),
            )
        }
    }
}

/**
 * Chat Settings panel for on-device AI catch-up digests, smart replies, governance, and
 * per-thread opt-out management.
 */
@Composable
fun ChatIntelligenceSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val digestEnabled by host.chatAiDigestEnabled.collectAsStateWithLifecycle()
    val smartReplyEnabled by host.chatAiSmartReplyEnabled.collectAsStateWithLifecycle()
    val smartReplyAutoSend by host.chatAiSmartReplyAutoSend.collectAsStateWithLifecycle()
    val unreadThreshold by host.chatAiDigestUnreadThreshold.collectAsStateWithLifecycle()
    val wifiOnly by host.chatAiWifiOnly.collectAsStateWithLifecycle()
    val optedOutThreads by host.chatAiOptOutThreadIds.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val knownGroupNames by host.session.knownGroupNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val capability by host.chatIntelligenceController.capabilityStatus.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        host.chatIntelligenceController.refreshCapabilityStatus()
    }

    val capabilityLabel = when (capability) {
        ChatAiCapabilityStatus.AVAILABLE -> stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_capability_aicore", "On-device AI (AICore) ready"))
        ChatAiCapabilityStatus.DOWNLOADABLE -> stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_capability_downloadable", "On-device AI model available (using highlights)"))
        ChatAiCapabilityStatus.DOWNLOADING -> stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_capability_downloading", "Preparing on-device AI model (using highlights)"))
        ChatAiCapabilityStatus.UNAVAILABLE -> stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_capability_extractive", "Universal on-device highlights active"))
    }
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)

    ThemedToolPanel(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_title", "On-Device Chat AI")),
        subtitle = capabilityLabel,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag("settings_chat_ai_panel"),
    ) {
        Text(
            text = stringResource(FeatureSocialR.string.settings_chat_ai_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        ThemedSwitchRow(
            title = stringResource(FeatureSocialR.string.settings_chat_ai_digest_title),
            summary = stringResource(FeatureSocialR.string.settings_chat_ai_digest_summary),
            checked = digestEnabled,
            onCheckedChange = host::setChatAiDigestEnabled,
            modifier = Modifier.testTag("settings_chat_ai_digest_switch"),
        )

        if (digestEnabled) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.settings_chat_ai_threshold_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    for (option in THRESHOLD_OPTIONS) {
                        ThemedChip(
                            selected = unreadThreshold == option,
                            onClick = { host.setChatAiDigestUnreadThreshold(option) },
                            label = {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_threshold_option", "%1\$d+"), option),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_chat_ai_threshold_$option"),
                        )
                    }
                }
            }
        }

        ThemedSwitchRow(
            title = stringResource(FeatureSocialR.string.settings_chat_ai_smart_reply_title),
            summary = stringResource(FeatureSocialR.string.settings_chat_ai_smart_reply_summary),
            checked = smartReplyEnabled,
            onCheckedChange = host::setChatAiSmartReplyEnabled,
            modifier = Modifier.testTag("settings_chat_ai_smart_reply_switch"),
        )

        if (smartReplyEnabled) {
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.settings_chat_ai_smart_reply_autosend_title),
                summary = stringResource(FeatureSocialR.string.settings_chat_ai_smart_reply_autosend_summary),
                checked = smartReplyAutoSend,
                onCheckedChange = host::setChatAiSmartReplyAutoSend,
                modifier = Modifier.testTag("settings_chat_ai_smart_reply_autosend_switch"),
            )
        }

        ThemedSwitchRow(
            title = stringResource(FeatureSocialR.string.settings_chat_ai_wifi_only_title),
            summary = stringResource(FeatureSocialR.string.settings_chat_ai_wifi_only_summary),
            checked = wifiOnly,
            onCheckedChange = host::setChatAiWifiOnly,
            modifier = Modifier.testTag("settings_chat_ai_wifi_only_switch"),
        )

        if (optedOutThreads.isNotEmpty()) {
            PausedAiThreadsSection(
                optedOutThreads = optedOutThreads,
                groups = groups,
                knownGroupNames = knownGroupNames,
                friends = friends,
                knownNames = knownNames,
                onResumeThread = { threadKey -> host.setChatAiThreadOptOut(threadKey, false) },
                onClearAllThreads = host::clearAllChatAiThreadOptOuts,
            )
        }
    }
}

@Composable
private fun PausedAiThreadsSection(
    optedOutThreads: Set<String>,
    groups: List<GroupInfo>,
    knownGroupNames: Map<UUID, String>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    onResumeThread: (String) -> Unit,
    onClearAllThreads: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var confirmClearAll by remember { mutableStateOf(false) }

    val labelComparator = LocaleFormatters.stringComparator()
    val resolvedRows = optedOutThreads.map { threadKey ->
        threadKey to resolvePausedAiThreadLabel(
            threadKey = threadKey,
            groups = groups,
            knownGroupNames = knownGroupNames,
            friends = friends,
            knownNames = knownNames,
        )
    }.sortedWith(
        compareBy<Pair<String, String>, String>(labelComparator) { it.second }
            .thenBy { it.first },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_chat_ai_paused_threads_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_paused_threads_header", "Paused chats")),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("settings_chat_ai_paused_threads_header"),
        )
        resolvedRows.forEach { (threadKey, label) ->
            ThemedSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_chat_ai_paused_thread_$threadKey"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_chat_ai_paused_thread_label_$threadKey"),
                    )
                    ThemedButton(
                        onClick = { onResumeThread(threadKey) },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_chat_ai_resume_thread_$threadKey"),
                    ) {
                        Text(text = stringResource(FeatureSocialR.string.settings_chat_ai_resume_thread_action))
                    }
                }
            }
        }
        if (optedOutThreads.size > 1) {
            ThemedButton(
                onClick = { confirmClearAll = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_chat_ai_clear_optouts_button"),
            ) {
                Text(
                    text = pluralStringResource(
                        FeatureSocialR.plurals.settings_chat_ai_clear_optouts_action,
                        optedOutThreads.size,
                        optedOutThreads.size,
                    ),
                )
            }
        }
    }

    if (confirmClearAll && optedOutThreads.size > 1) {
        ThemedAlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = stringResource(FeatureSocialR.string.settings_chat_ai_clear_optouts_dialog_title),
            text = {
                Text(
                    text = pluralStringResource(
                        FeatureSocialR.plurals.settings_chat_ai_clear_optouts_dialog_message,
                        optedOutThreads.size,
                        optedOutThreads.size,
                    ),
                )
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        confirmClearAll = false
                        onClearAllThreads()
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_chat_ai_clear_optouts_confirm"),
                ) {
                    Text(text = stringResource(ViewerResourceBridge.stringResByName("settings_chat_ai_clear_optouts_confirm", "Re-enable all")))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmClearAll = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_chat_ai_clear_optouts_cancel"),
                ) {
                    Text(text = stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
            },
            modifier = Modifier.testTag("settings_chat_ai_clear_optouts_dialog"),
        )
    }
}

@Composable
private fun resolvePausedAiThreadLabel(
    threadKey: String,
    groups: List<GroupInfo>,
    knownGroupNames: Map<UUID, String>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
): String = when {
    threadKey == ChatIntelligenceController.localThreadKey() -> {
        stringResource(FeatureSocialR.string.settings_chat_ai_thread_local)
    }

    threadKey.startsWith(GROUP_THREAD_PREFIX) -> {
        val rawId = threadKey.removePrefix(GROUP_THREAD_PREFIX)
        val groupId = storedIdentityUuid(rawId)
        val cachedName = groupId?.let { id ->
            groups.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
                ?: knownGroupNames[id]?.takeIf { it.isNotBlank() }
        }
        cachedName ?: stringResource(
            FeatureSocialR.string.settings_chat_ai_thread_group_fallback,
            shortThreadId(rawId),
        )
    }

    threadKey.startsWith(IM_THREAD_PREFIX) -> {
        val rawId = threadKey.removePrefix(IM_THREAD_PREFIX)
        val peerId = storedIdentityUuid(rawId)
        val cachedName = peerId?.let { id ->
            friends.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
                ?: knownNames[id]?.takeIf { it.isNotBlank() }
        }
        cachedName ?: stringResource(
            FeatureSocialR.string.settings_chat_ai_thread_im_fallback,
            shortThreadId(rawId),
        )
    }

    else -> {
        stringResource(
            FeatureSocialR.string.settings_chat_ai_thread_unknown_fallback,
            shortThreadId(threadKey),
        )
    }
}

private fun shortThreadId(rawId: String): String {
    val trimmed = rawId.trim()
    return when {
        trimmed.isEmpty() -> "—"
        trimmed.length > 8 -> trimmed.take(8)
        else -> trimmed
    }
}

private const val GROUP_THREAD_PREFIX = "group_"
private const val IM_THREAD_PREFIX = "im_"

private val THRESHOLD_OPTIONS = listOf(3, 5, 10, 20)

/**
 * Helper composable for IM and Group threads in `ChatScreen` that renders the collapsible
 * catch-up digest card when a digest state is active for [threadKey], and cancels in-flight
 * thread jobs on dispose.
 */
@Composable
fun ChatThreadDigestHeader(
    host: ViewerHost,
    threadKey: String,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(threadKey) {
        onDispose {
            host.chatIntelligenceController.cancelThreadJobs(threadKey, clearState = false)
        }
    }
    val digestStates by host.chatIntelligenceController.digestStates.collectAsStateWithLifecycle()
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val state = digestStates[threadKey] ?: return
    ChatCatchUpDigestCard(
        state = state,
        onToggleExpanded = { host.chatIntelligenceController.toggleDigestExpanded(threadKey) },
        onDismiss = { host.chatIntelligenceController.dismissDigest(threadKey) },
        onOpenSlurl = if (privacyPolicy.hideLocation) {
            null
        } else {
            { uri ->
                if (!privacyPolicy.hideLocation) {
                    val _ = host.handleViewerUri(uri, sourceLabel = null)
                }
            }
        },
        modifier = modifier,
    )
}

/**
 * Helper composable that requests contextual smart replies for [threadKey] and renders
 * [SmartReplyChipStrip] above `Composer`, honoring user preference for insert-draft vs auto-send.
 */
@Composable
fun ChatThreadSmartReplyStrip(
    host: ViewerHost,
    threadKey: String,
    messages: List<app.linkpoint.core.chat.ChatDigestMessage>,
    isPeerMuted: Boolean,
    onInsertDraft: (String) -> Unit,
    onAutoSend: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val smartRepliesMap by host.chatIntelligenceController.smartReplies.collectAsStateWithLifecycle()
    val smartReplyEnabled by host.chatAiSmartReplyEnabled.collectAsStateWithLifecycle()
    val autoSend by host.chatAiSmartReplyAutoSend.collectAsStateWithLifecycle()
    val optedOutThreads by host.chatAiOptOutThreadIds.collectAsStateWithLifecycle()
    val optedOut = threadKey in optedOutThreads

    LaunchedEffect(threadKey, messages, isPeerMuted, smartReplyEnabled, optedOut) {
        host.chatIntelligenceController.requestSmartReplies(
            threadKey = threadKey,
            recentMessages = messages,
            isPeerMuted = isPeerMuted,
        )
    }

    val suggestions = smartRepliesMap[threadKey].orEmpty()
    if (suggestions.isNotEmpty() && smartReplyEnabled && !isPeerMuted && !optedOut) {
        SmartReplyChipStrip(
            suggestions = suggestions,
            onSelectSuggestion = { reply ->
                if (autoSend) {
                    onAutoSend(reply)
                } else {
                    onInsertDraft(reply)
                }
            },
            modifier = modifier,
        )
    }
}

/**
 * Overflow menu item allowing residents to opt a sensitive IM or Group thread out of on-device
 * AI digests and smart replies.
 */
@Composable
fun ChatAiOptOutMenuItem(
    host: ViewerHost,
    threadKey: String,
    onAfterClick: () -> Unit,
    testTag: String,
) {
    val optedOutThreads by host.chatAiOptOutThreadIds.collectAsStateWithLifecycle()
    val isOptedOut = threadKey in optedOutThreads
    app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem(
        text = {
            Text(
                text = stringResource(
                    if (isOptedOut) FeatureSocialR.string.chat_ai_thread_resume else FeatureSocialR.string.chat_ai_thread_opt_out,
                ),
            )
        },
        leadingIcon = {
            Icon(
                imageVector = LinkpointIcons.System.EffectsSparkle,
                contentDescription = null,
            )
        },
        onClick = {
            onAfterClick()
            host.toggleChatAiThreadOptOut(threadKey)
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag),
    )
}

@JvmName("chatEntriesToDigestMessages")
fun List<app.linkpoint.core.model.ChatEntry>.toDigestMessages(): List<app.linkpoint.core.chat.ChatDigestMessage> = map { entry ->
    app.linkpoint.core.chat.ChatDigestMessage(
        id = entry.id,
        senderName = entry.fromName,
        text = entry.text,
        timestampMs = entry.timestampMs,
        isOutgoing = entry.outgoing,
        isSystem = entry.kind == app.linkpoint.core.model.ChatKind.SYSTEM,
        senderId = entry.fromId,
    )
}

@JvmName("groupChatEntriesToDigestMessages")
fun List<app.linkpoint.core.model.GroupChatEntry>.toDigestMessages(): List<app.linkpoint.core.chat.ChatDigestMessage> = map { entry ->
    app.linkpoint.core.chat.ChatDigestMessage(
        id = entry.id,
        senderName = entry.fromName,
        text = entry.text,
        timestampMs = entry.timestampMs,
        isOutgoing = entry.outgoing,
        isSystem = false,
        senderId = entry.fromId,
    )
}

@Composable
fun ImUnreadCaptureEffect(
    host: ViewerHost,
    sessionId: java.util.UUID?,
    peerId: java.util.UUID,
    peerName: String,
    sessionUnread: Int,
    lines: List<app.linkpoint.core.model.ChatEntry>,
) {
    val threadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(peerId.toString())
    LaunchedEffect(sessionId, sessionUnread) {
        if (sessionId != null) {
            if (sessionUnread > 0) {
                val _ = host.chatIntelligenceController.captureAndSummarizeUnread(
                    threadKey = threadKey,
                    threadTitle = peerName,
                    messages = lines.toDigestMessages(),
                    unreadCount = sessionUnread,
                )
            }
            host.session.markImSessionRead(sessionId)
        }
    }
}

@Composable
fun ImSmartReplyBanner(
    host: ViewerHost,
    peerId: java.util.UUID,
    peerName: String,
    lines: List<app.linkpoint.core.model.ChatEntry>,
    isPeerMuted: Boolean,
    draftKey: app.linkpoint.viewer.ChatDraftKey,
    disconnectedMsg: String,
    onError: (String) -> Unit,
) {
    val threadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(peerId.toString())
    val digestMessages = androidx.compose.runtime.remember(lines) { lines.toDigestMessages() }
    val queueFullMsg = stringResource(ViewerResourceBridge.stringResByName("chat_queue_full_error", "Outbox is full. Wait for reconnect or cancel a queued message."))
    val rlvaImRestrictedMsg = stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_im_restricted", "RLVa restriction active: instant messages are blocked"))
    ChatThreadSmartReplyStrip(
        host = host,
        threadKey = threadKey,
        messages = digestMessages,
        isPeerMuted = isPeerMuted,
        onInsertDraft = { host.chatDrafts.setDraft(draftKey, it) },
        onAutoSend = { reply ->
            val _ = dispatchPrivateImWithRlvaGuard(
                host = host,
                peerId = peerId,
                peerName = peerName,
                outgoingText = reply,
                payload = reply,
                draftKey = null,
                disconnectedMsg = disconnectedMsg,
                queueFullMsg = queueFullMsg,
                rlvaImRestrictedMsg = rlvaImRestrictedMsg,
                onError = { msg -> if (msg != null) onError(msg) },
            )
        },
    )
}

@Composable
fun GroupUnreadCaptureEffect(
    host: ViewerHost,
    groupId: java.util.UUID,
    groupName: String,
    unreadCount: Int,
    lines: List<app.linkpoint.core.model.GroupChatEntry>,
) {
    val threadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(groupId.toString())
    LaunchedEffect(groupId, unreadCount) {
        if (unreadCount > 0) {
            val _ = host.chatIntelligenceController.captureAndSummarizeUnread(
                threadKey = threadKey,
                threadTitle = groupName,
                messages = lines.toDigestMessages(),
                unreadCount = unreadCount,
            )
        }
        host.session.markGroupChatRead(groupId)
    }
}

@Composable
fun GroupSmartReplyBanner(
    host: ViewerHost,
    groupId: java.util.UUID,
    groupName: String,
    lines: List<app.linkpoint.core.model.GroupChatEntry>,
    draftKey: app.linkpoint.viewer.ChatDraftKey,
    disconnectedMsg: String,
    onError: (String) -> Unit,
) {
    val threadKey = app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(groupId.toString())
    val digestMessages = androidx.compose.runtime.remember(lines) { lines.toDigestMessages() }
    val queueFullMsg = stringResource(ViewerResourceBridge.stringResByName("chat_queue_full_error", "Outbox is full. Wait for reconnect or cancel a queued message."))
    val rlvaImRestrictedMsg = stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_im_restricted", "RLVa restriction active: instant messages are blocked"))
    ChatThreadSmartReplyStrip(
        host = host,
        threadKey = threadKey,
        messages = digestMessages,
        isPeerMuted = false,
        onInsertDraft = { host.chatDrafts.setDraft(draftKey, it) },
        onAutoSend = { reply ->
            val _ = dispatchGroupChatWithRlvaGuard(
                host = host,
                groupId = groupId,
                groupName = groupName,
                outgoingText = reply,
                payload = reply,
                draftKey = null,
                disconnectedMsg = disconnectedMsg,
                queueFullMsg = queueFullMsg,
                rlvaImRestrictedMsg = rlvaImRestrictedMsg,
                onError = { msg -> if (msg != null) onError(msg) },
            )
        },
    )
}
