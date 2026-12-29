package app.linkpoint.viewer.ui

import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.KeywordAlertBadge
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Top-level Keyword Alerts panel in Settings for configuring custom chat keywords, avatar name
 * matching, whole-word boundaries, watched channel scopes, themed highlight accent, live preview,
 * and dedicated Keyword Alerts notification tone controls.
 */
@Composable
fun KeywordAlertsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val config by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val toneUris by host.notificationToneUris.collectAsStateWithLifecycle()
    val revisions by host.notificationChannelRevisions.collectAsStateWithLifecycle()

    val channel = BackgroundNotificationChannel.KEYWORD_ALERTS
    val storedTone = toneUris[channel]
    val isSilent = Prefs.isSilentNotificationTone(storedTone)
    val defaultToneLabel = viewerStringResource("sound_notif_tone_default", "System Default")
    val silentToneLabel = viewerStringResource("sound_notif_tone_silent", "Silent")
    val resolvedToneTitle = rememberResolvedNotificationToneTitle(
        context = ctx,
        toneUri = storedTone,
        defaultLabel = defaultToneLabel,
        silentLabel = silentToneLabel,
        ioDispatcher = ioDispatcher,
    )

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                host.stopNotificationTonePreview()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.stopNotificationTonePreview()
        }
    }

    val tonePickerCoordinator = rememberNotificationTonePickerCoordinator(
        host = host,
        ioDispatcher = ioDispatcher,
    )

    val keywordAlertsTitle = viewerStringResource("settings_keyword_alerts_title", "Keyword Alerts")
    val pickerTitle = viewerStringResource("sound_notif_picker_title", "Choose tone for %1\$s", keywordAlertsTitle)
    val previewCd = viewerStringResource("sound_notif_preview_cd", "Preview %1\$s", keywordAlertsTitle)

    fun previewTone() {
        val _ = host.previewNotificationTone(channel)
    }

    fun openChannelSettings() {
        val activeRevision = (revisions[channel] ?: 1).coerceAtLeast(1)
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = { host.backgroundNotifications.ensureChannelsRegistered() },
            buildIntent = {
                BackgroundNotificationManager.buildChannelSettingsIntent(
                    packageName = ctx.packageName,
                    channel = channel,
                    revision = (host.notificationChannelRevisions.value[channel] ?: activeRevision).coerceAtLeast(1),
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun requestTonePicker() {
        tonePickerCoordinator.requestTonePicker(
            NotificationTonePickerRequest(
                channelTitle = keywordAlertsTitle,
                channelKey = channel.channelId,
                ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
                storedTone = storedTone,
                pickerTitle = pickerTitle,
                channelName = channel.name,
                onOpenSettings = ::openChannelSettings,
            ),
        )
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)
    val highlightStyle = resolveKeywordAlertStyle(config.highlightStyle)
    val previewKeywordsFallback = viewerStringResource("settings_keyword_alerts_input_placeholder", "Kalea, music, event, teleport")
    val previewMatcher = remember(config, host.session.selfName, previewKeywordsFallback) {
        val previewConfig = if (config.rawKeywords.isBlank() && !config.includeAvatarName) {
            config.copy(rawKeywords = previewKeywordsFallback)
        } else if (config.rawKeywords.isBlank() && host.session.selfName.isNullOrBlank()) {
            config.copy(rawKeywords = previewKeywordsFallback)
        } else {
            config
        }
        KeywordAlertMatcher.compile(previewConfig, host.session.selfName)
    }
    val previewBody = viewerStringResource("settings_keyword_alerts_preview_body", "Hey Kalea, the live music event starts at the plaza in five minutes!")
    val isPreviewMatch = remember(previewMatcher, previewBody) {
        previewMatcher.findMatchesForPreview(previewBody).isNotEmpty()
    }
    val keywordAlertStateA11y = viewerStringResource("chat_keyword_alert_state_a11y", "Keyword alert matched")

    ThemedToolPanel(
        title = keywordAlertsTitle,
        subtitle = viewerStringResource("settings_keyword_alerts_subtitle", "Highlight mentions and bypass muted channels"),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_KEYWORD_ALERTS_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_keyword_alerts_enable_title", "Enable keyword alerts"),
            summary = viewerStringResource("settings_keyword_alerts_enable_summary", "Alert when custom words appear in chat"),
            checked = config.enabled,
            onCheckedChange = host::setKeywordAlertsEnabled,
            modifier = Modifier.testTag("settings_keyword_alerts_enabled_toggle"),
        )
        ThemedTextField(
            value = config.rawKeywords,
            onValueChange = host::setKeywordAlertsList,
            label = { Text(viewerStringResource("settings_keyword_alerts_input_label", "Keywords")) },
            placeholder = { Text(previewKeywordsFallback) },
            supportingText = { Text(viewerStringResource("settings_keyword_alerts_input_hint", "Separate keywords with commas or new lines")) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_keyword_alerts_input"),
        )
        ThemedTextField(
            value = config.rawNegativeKeywords,
            onValueChange = host::setKeywordAlertsNegativeList,
            label = { Text(viewerStringResource("settings_keyword_alerts_negative_label", "Muted spam keywords (global)")) },
            placeholder = { Text(viewerStringResource("settings_keyword_alerts_negative_placeholder", "giveaway, raffle, subscribe")) },
            supportingText = { Text(viewerStringResource("settings_keyword_alerts_negative_hint", "Suppresses group chimes, spoken readout, and push alerts when matched")) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_keyword_alerts_negative_input"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_keyword_alerts_include_avatar_title", "Include my avatar name"),
            checked = config.includeAvatarName,
            onCheckedChange = host::setKeywordAlertsIncludeAvatarName,
            modifier = Modifier.testTag("settings_keyword_alerts_avatar_name_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_keyword_alerts_whole_words_title", "Match whole words only"),
            checked = config.wholeWordsOnly,
            onCheckedChange = host::setKeywordAlertsWholeWords,
            modifier = Modifier.testTag("settings_keyword_alerts_whole_words_toggle"),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = viewerStringResource("settings_keyword_alerts_watch_channels_label", "Watch channels"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = viewerStringResource("sound_notif_channel_local_chat_title", "Local Chat"),
                    checked = config.watchLocalChat,
                    onClick = { host.setKeywordAlertsWatchLocal(!config.watchLocalChat) },
                    modifier = Modifier.testTag("settings_keyword_scope_local"),
                )
                ThemedChip(
                    label = viewerStringResource("sound_notif_channel_private_im_title", "Private IMs"),
                    checked = config.watchPrivateIm,
                    onClick = { host.setKeywordAlertsWatchPrivateIm(!config.watchPrivateIm) },
                    modifier = Modifier.testTag("settings_keyword_scope_private_im"),
                )
                ThemedChip(
                    label = viewerStringResource("sound_notif_channel_group_chat_title", "Group Chat & Notices"),
                    checked = config.watchGroupChat,
                    onClick = { host.setKeywordAlertsWatchGroup(!config.watchGroupChat) },
                    modifier = Modifier.testTag("settings_keyword_scope_group"),
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = viewerStringResource("settings_keyword_alerts_highlight_style_label", "Highlight accent"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val styleOptions = listOf(
                    KeywordHighlightStyle.AMBER to ViewerResourceBridge.stringResByName("settings_keyword_highlight_amber", "Amber"),
                    KeywordHighlightStyle.PRIMARY to ViewerResourceBridge.stringResByName("settings_keyword_highlight_primary", "Primary"),
                    KeywordHighlightStyle.TERTIARY to ViewerResourceBridge.stringResByName("settings_keyword_highlight_tertiary", "Tertiary"),
                    KeywordHighlightStyle.ERROR to ViewerResourceBridge.stringResByName("settings_keyword_highlight_alert", "Alert"),
                )
                for ((style, labelRes) in styleOptions) {
                    ThemedChip(
                        label = stringResource(labelRes),
                        selected = config.highlightStyle == style,
                        accent = resolveKeywordHighlightColor(style),
                        role = Role.RadioButton,
                        onClick = { host.setKeywordAlertsHighlightStyle(style) },
                        modifier = Modifier.testTag("settings_keyword_highlight_${style.key}"),
                    )
                }
            }
        }
        ThemedSurface(
            shape = MaterialTheme.shapes.medium,
            containerColor = if (isPreviewMatch) highlightStyle.bubbleSurface else cs.surfaceContainer,
            border = LocalLinkpointLook.current.borderStroke(color = if (isPreviewMatch) highlightStyle.bubbleBorder else cs.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    if (isPreviewMatch) {
                        stateDescription = keywordAlertStateA11y
                    }
                }
                .testTag("settings_keyword_alerts_preview_bubble"),
        ) {
            Column(
                modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = viewerStringResource("settings_keyword_alerts_preview_sender", "Aria Vance"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPreviewMatch) highlightStyle.bodyText else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "· ${viewerStringResource("settings_keyword_alerts_preview_time", "7:14 PM")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                    if (isPreviewMatch) {
                        KeywordAlertBadge(
                            style = highlightStyle,
                            modifier = Modifier.testTag("settings_keyword_alerts_preview_badge"),
                        )
                    }
                }
                LinkifiedMessageText(
                    messageId = "settings_keyword_preview",
                    rawText = previewBody,
                    onLinkClick = {},
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isPreviewMatch) highlightStyle.bodyText else cs.onSurface,
                    keywordMatcher = previewMatcher,
                    keywordHighlightColor = highlightStyle.spanForeground,
                    keywordAlertStyle = highlightStyle,
                    ignoreKeywordScope = true,
                )
            }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_keyword_alerts_tone_actions"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = ::requestTonePicker,
                enabled = config.enabled,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_keyword_alerts_choose_tone"),
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = viewerStringResource("sound_notif_choose_tone", "Choose Tone"),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        text = resolvedToneTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            ThemedButton(
                onClick = ::previewTone,
                enabled = config.enabled && !isSilent,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                playInteractionSound = false,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_keyword_alerts_preview_tone"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.VolumeOn,
                    contentDescription = previewCd,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = viewerStringResource("sound_notif_preview", "Preview"),
                )
            }
            ThemedButton(
                onClick = ::openChannelSettings,
                enabled = config.enabled,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_keyword_alerts_os_settings"),
            ) {
                Text(
                    text = viewerStringResource("sound_notif_os_settings", "OS Settings"),
                )
            }
        }
        NotificationUnreadableToneNotice(coordinator = tonePickerCoordinator)
    }

    NotificationDndRotationGuardDialog(coordinator = tonePickerCoordinator)
}
