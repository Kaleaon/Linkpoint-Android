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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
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
import app.linkpoint.viewer.activeDeliveryChannelAccountScope
import app.linkpoint.viewer.activeDeliveryChannelRevision
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.resetKeywordAlertSettingsForActiveAccount
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.AccountScopeBanner
import app.linkpoint.viewer.ui.components.KeywordAlertBadge
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import app.linkpoint.feature.settings.R as FeatureSettingsR

internal const val KEYWORD_ALERTS_PERSIST_DEBOUNCE_MS = 300L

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
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val (_, activeResidentName) = host.activeGridAndResident()
    val accountKey = host.activeAccountKey()
    val toneUris by host.notificationToneUris.collectAsStateWithLifecycle()

    var keywordsDraft by remember { mutableStateOf(config.rawKeywords) }
    var negativeKeywordsDraft by remember { mutableStateOf(config.rawNegativeKeywords) }
    var lastCommittedKeywords by remember { mutableStateOf(config.rawKeywords) }
    var lastCommittedNegativeKeywords by remember { mutableStateOf(config.rawNegativeKeywords) }
    var keywordsFocused by remember { mutableStateOf(false) }
    var negativeKeywordsFocused by remember { mutableStateOf(false) }
    var lastSyncedAccountKey by remember { mutableStateOf(accountKey) }

    fun flushKeywordsDraft() {
        if (keywordsDraft != lastCommittedKeywords) {
            val toPersist = keywordsDraft
            lastCommittedKeywords = toPersist
            host.setKeywordAlertsList(toPersist)
        }
    }

    fun flushNegativeKeywordsDraft() {
        if (negativeKeywordsDraft != lastCommittedNegativeKeywords) {
            val toPersist = negativeKeywordsDraft
            lastCommittedNegativeKeywords = toPersist
            host.setKeywordAlertsNegativeList(toPersist)
        }
    }

    LaunchedEffect(keywordsDraft, host) {
        if (keywordsDraft != lastCommittedKeywords) {
            delay(KEYWORD_ALERTS_PERSIST_DEBOUNCE_MS)
            flushKeywordsDraft()
        }
    }

    LaunchedEffect(negativeKeywordsDraft, host) {
        if (negativeKeywordsDraft != lastCommittedNegativeKeywords) {
            delay(KEYWORD_ALERTS_PERSIST_DEBOUNCE_MS)
            flushNegativeKeywordsDraft()
        }
    }

    LaunchedEffect(accountKey, config.rawKeywords, config.rawNegativeKeywords, keywordsFocused, negativeKeywordsFocused) {
        if (accountKey != lastSyncedAccountKey) {
            lastSyncedAccountKey = accountKey
            keywordsDraft = config.rawKeywords
            lastCommittedKeywords = config.rawKeywords
            negativeKeywordsDraft = config.rawNegativeKeywords
            lastCommittedNegativeKeywords = config.rawNegativeKeywords
        } else {
            if (!keywordsFocused && config.rawKeywords != lastCommittedKeywords) {
                keywordsDraft = config.rawKeywords
                lastCommittedKeywords = config.rawKeywords
            }
            if (!negativeKeywordsFocused && config.rawNegativeKeywords != lastCommittedNegativeKeywords) {
                negativeKeywordsDraft = config.rawNegativeKeywords
                lastCommittedNegativeKeywords = config.rawNegativeKeywords
            }
        }
    }

    DisposableEffect(host) {
        onDispose {
            flushKeywordsDraft()
            flushNegativeKeywordsDraft()
        }
    }

    val channel = BackgroundNotificationChannel.KEYWORD_ALERTS
    val storedTone = toneUris[channel]
    val isSilent = Prefs.isSilentNotificationTone(storedTone)
    val defaultToneLabel = stringResource(FeatureSettingsR.string.sound_notif_tone_default)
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
                flushKeywordsDraft()
                flushNegativeKeywordsDraft()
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

    val keywordAlertsTitle = stringResource(FeatureSettingsR.string.settings_keyword_alerts_title)
    val pickerTitle = stringResource(FeatureSettingsR.string.sound_notif_picker_title, keywordAlertsTitle)
    val previewCd = stringResource(FeatureSettingsR.string.sound_notif_preview_cd, keywordAlertsTitle)

    fun previewTone() {
        val _ = host.previewNotificationTone(channel)
    }

    fun openChannelSettings() {
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = { host.backgroundNotifications.ensureChannelsRegistered() },
            buildIntent = {
                val accountScope = host.activeDeliveryChannelAccountScope(channel)
                val revision = host.activeDeliveryChannelRevision(channel, accountScope)
                BackgroundNotificationManager.buildChannelSettingsIntent(
                    packageName = ctx.packageName,
                    channel = channel,
                    revision = revision,
                    accountScope = accountScope,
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
    val previewKeywordsFallback = stringResource(FeatureSettingsR.string.settings_keyword_alerts_input_placeholder)
    val previewMatcher = remember(config, keywordsDraft, negativeKeywordsDraft, host.session.selfName, previewKeywordsFallback) {
        val draftConfig = config.copy(
            rawKeywords = keywordsDraft,
            rawNegativeKeywords = negativeKeywordsDraft,
        )
        val previewConfig = if (draftConfig.rawKeywords.isBlank() && !draftConfig.includeAvatarName) {
            draftConfig.copy(rawKeywords = previewKeywordsFallback)
        } else if (draftConfig.rawKeywords.isBlank() && host.session.selfName.isNullOrBlank()) {
            draftConfig.copy(rawKeywords = previewKeywordsFallback)
        } else {
            draftConfig
        }
        KeywordAlertMatcher.compile(previewConfig, host.session.selfName)
    }
    val previewBody = stringResource(FeatureSettingsR.string.settings_keyword_alerts_preview_body)
    val isPreviewMatch = remember(previewMatcher, previewBody) {
        previewMatcher.findMatchesForPreview(previewBody).isNotEmpty()
    }
    val keywordAlertStateA11y = viewerStringResource("chat_keyword_alert_state_a11y", "Keyword alert matched")

    ThemedToolPanel(
        title = keywordAlertsTitle,
        subtitle = stringResource(FeatureSettingsR.string.settings_keyword_alerts_subtitle),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_KEYWORD_ALERTS_PANEL_KEY),
    ) {
        val keywordBannerResident = activeResidentName.trim().ifBlank { "Resident" }
        val keywordBannerGrid = activeGrid.label.trim().ifBlank { "Second Life" }
        AccountScopeBanner(
            residentName = activeResidentName,
            gridLabel = activeGrid.label,
            onResetForAccount = {
                host.resetKeywordAlertSettingsForActiveAccount()
                val resetConfig = host.keywordAlertConfig.value
                keywordsDraft = resetConfig.rawKeywords
                lastCommittedKeywords = resetConfig.rawKeywords
                negativeKeywordsDraft = resetConfig.rawNegativeKeywords
                lastCommittedNegativeKeywords = resetConfig.rawNegativeKeywords
            },
            modifier = Modifier.testTag("keyword_alerts_account_scope_banner"),
            resetButtonTestTag = "keyword_alerts_account_scope_reset",
            confirmResetTitle = stringResource(FeatureSettingsR.string.settings_keyword_alerts_reset_confirm_title),
            confirmResetMessage = stringResource(
                FeatureSettingsR.string.settings_keyword_alerts_reset_confirm_message,
                keywordBannerResident,
                keywordBannerGrid,
            ),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_keyword_alerts_enable_title),
            summary = stringResource(FeatureSettingsR.string.settings_keyword_alerts_enable_summary),
            checked = config.enabled,
            onCheckedChange = host::setKeywordAlertsEnabled,
            modifier = Modifier.testTag("settings_keyword_alerts_enabled_toggle"),
        )
        ThemedTextField(
            value = keywordsDraft,
            onValueChange = { keywordsDraft = it },
            label = { Text(stringResource(FeatureSettingsR.string.settings_keyword_alerts_input_label)) },
            placeholder = { Text(previewKeywordsFallback) },
            supportingText = { Text(stringResource(FeatureSettingsR.string.settings_keyword_alerts_input_hint)) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focusState ->
                    val wasFocused = keywordsFocused
                    keywordsFocused = focusState.isFocused
                    if (wasFocused && !focusState.isFocused) {
                        flushKeywordsDraft()
                    }
                }
                .testTag("settings_keyword_alerts_input"),
        )
        ThemedTextField(
            value = negativeKeywordsDraft,
            onValueChange = { negativeKeywordsDraft = it },
            label = { Text(stringResource(FeatureSettingsR.string.settings_keyword_alerts_negative_label)) },
            placeholder = { Text(stringResource(FeatureSettingsR.string.settings_keyword_alerts_negative_placeholder)) },
            supportingText = { Text(stringResource(FeatureSettingsR.string.settings_keyword_alerts_negative_hint)) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focusState ->
                    val wasFocused = negativeKeywordsFocused
                    negativeKeywordsFocused = focusState.isFocused
                    if (wasFocused && !focusState.isFocused) {
                        flushNegativeKeywordsDraft()
                    }
                }
                .testTag("settings_keyword_alerts_negative_input"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_keyword_alerts_include_avatar_title),
            checked = config.includeAvatarName,
            onCheckedChange = host::setKeywordAlertsIncludeAvatarName,
            modifier = Modifier.testTag("settings_keyword_alerts_avatar_name_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_keyword_alerts_whole_words_title),
            checked = config.wholeWordsOnly,
            onCheckedChange = host::setKeywordAlertsWholeWords,
            modifier = Modifier.testTag("settings_keyword_alerts_whole_words_toggle"),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_keyword_alerts_watch_channels_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(FeatureSettingsR.string.sound_notif_channel_local_chat_title),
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
                text = stringResource(FeatureSettingsR.string.settings_keyword_alerts_highlight_style_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val styleOptions = listOf(
                    KeywordHighlightStyle.AMBER to FeatureSettingsR.string.settings_keyword_highlight_amber,
                    KeywordHighlightStyle.PRIMARY to ViewerResourceBridge.stringResByName("settings_keyword_highlight_primary", "Primary"),
                    KeywordHighlightStyle.TERTIARY to FeatureSettingsR.string.settings_keyword_highlight_tertiary,
                    KeywordHighlightStyle.ERROR to FeatureSettingsR.string.settings_keyword_highlight_alert,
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
        val previewLook = LocalLinkpointLook.current
        val requestedPreviewContainerColor = if (isPreviewMatch) highlightStyle.bubbleSurface else cs.surfaceContainer
        val resolvedPreviewContainerColor = resolveThemedSurfaceContainerColor(
            look = previewLook,
            colorScheme = cs,
            role = ThemedSurfaceRole.CARD,
            containerColor = requestedPreviewContainerColor,
            parentTonalTier = LocalTonalContainerTier.current,
        )
        ThemedSurface(
            containerColor = requestedPreviewContainerColor,
            borderColor = if (isPreviewMatch) highlightStyle.bubbleBorder else null,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    if (isPreviewMatch) {
                        stateDescription = keywordAlertStateA11y
                    }
                }
                .testTag("settings_keyword_alerts_preview_bubble"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = previewLook,
                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                        containerColor = resolvedPreviewContainerColor,
                    ),
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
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
                        color = if (isPreviewMatch) highlightStyle.bodyText else contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "· ${stringResource(FeatureSettingsR.string.settings_keyword_alerts_preview_time)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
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
                    color = if (isPreviewMatch) highlightStyle.bodyText else contentCs.onSurface,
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
                // ui-audio-quiet: tone preview button avoids masking the previewed alert tone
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
