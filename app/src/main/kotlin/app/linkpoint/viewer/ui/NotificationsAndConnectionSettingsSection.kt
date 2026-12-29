package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyChatBubbles
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.data.radarAlertChatRange
import app.linkpoint.viewer.data.radarAlertDrawDistance
import app.linkpoint.viewer.data.radarAlertLocalChat
import app.linkpoint.viewer.data.radarAlertRegion
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.radarAlertToast
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.KeywordAlertBadge
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

internal const val SETTINGS_KEYWORD_ALERTS_PANEL_KEY = "settings_keyword_alerts_panel"
internal const val SETTINGS_NOTIFICATIONS_PANEL_KEY = "settings_notifications_panel"
internal const val SETTINGS_CONNECTION_PANEL_KEY = "settings_connection_panel"

@Composable
internal fun resolveKeywordAlertStyle(
    style: KeywordHighlightStyle,
    baseSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
): ResolvedKeywordAlertStyle {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    return remember(style, cs, lp, baseSurface, highContrast) {
        KeywordAlertStyleResolver.resolve(
            style = style,
            colorScheme = cs,
            linkpointColors = lp,
            baseSurface = baseSurface,
            highContrast = highContrast,
        )
    }
}

@Composable
internal fun resolveKeywordHighlightColor(style: KeywordHighlightStyle): Color = resolveKeywordAlertStyle(style).chipAccent

/**
 * Top-level Keyword Alerts panel in Settings for configuring custom chat keywords, avatar name
 * matching, whole-word boundaries, watched channel scopes, themed highlight accent, live preview,
 * and dedicated Keyword Alerts notification tone controls.
 */
@Composable
internal fun KeywordAlertsSettingsPanel(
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
    val defaultToneLabel = stringResource(R.string.sound_notif_tone_default)
    val silentToneLabel = stringResource(R.string.sound_notif_tone_silent)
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

    val keywordAlertsTitle = stringResource(R.string.settings_keyword_alerts_title)
    val pickerTitle = stringResource(R.string.sound_notif_picker_title, keywordAlertsTitle)
    val previewCd = stringResource(R.string.sound_notif_preview_cd, keywordAlertsTitle)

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
    val previewKeywordsFallback = stringResource(R.string.settings_keyword_alerts_input_placeholder)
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
    val previewBody = stringResource(R.string.settings_keyword_alerts_preview_body)
    val isPreviewMatch = remember(previewMatcher, previewBody) {
        previewMatcher.findMatchesForPreview(previewBody).isNotEmpty()
    }
    val keywordAlertStateA11y = stringResource(R.string.chat_keyword_alert_state_a11y)

    ThemedToolPanel(
        title = keywordAlertsTitle,
        subtitle = stringResource(R.string.settings_keyword_alerts_subtitle),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_KEYWORD_ALERTS_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_keyword_alerts_enable_title),
            summary = stringResource(R.string.settings_keyword_alerts_enable_summary),
            checked = config.enabled,
            onCheckedChange = host::setKeywordAlertsEnabled,
            modifier = Modifier.testTag("settings_keyword_alerts_enabled_toggle"),
        )
        ThemedTextField(
            value = config.rawKeywords,
            onValueChange = host::setKeywordAlertsList,
            label = { Text(stringResource(R.string.settings_keyword_alerts_input_label)) },
            placeholder = { Text(previewKeywordsFallback) },
            supportingText = { Text(stringResource(R.string.settings_keyword_alerts_input_hint)) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_keyword_alerts_input"),
        )
        ThemedTextField(
            value = config.rawNegativeKeywords,
            onValueChange = host::setKeywordAlertsNegativeList,
            label = { Text(stringResource(R.string.settings_keyword_alerts_negative_label)) },
            placeholder = { Text(stringResource(R.string.settings_keyword_alerts_negative_placeholder)) },
            supportingText = { Text(stringResource(R.string.settings_keyword_alerts_negative_hint)) },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_keyword_alerts_negative_input"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_keyword_alerts_include_avatar_title),
            checked = config.includeAvatarName,
            onCheckedChange = host::setKeywordAlertsIncludeAvatarName,
            modifier = Modifier.testTag("settings_keyword_alerts_avatar_name_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_keyword_alerts_whole_words_title),
            checked = config.wholeWordsOnly,
            onCheckedChange = host::setKeywordAlertsWholeWords,
            modifier = Modifier.testTag("settings_keyword_alerts_whole_words_toggle"),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.settings_keyword_alerts_watch_channels_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(R.string.sound_notif_channel_local_chat_title),
                    checked = config.watchLocalChat,
                    onClick = { host.setKeywordAlertsWatchLocal(!config.watchLocalChat) },
                    modifier = Modifier.testTag("settings_keyword_scope_local"),
                )
                ThemedChip(
                    label = stringResource(R.string.sound_notif_channel_private_im_title),
                    checked = config.watchPrivateIm,
                    onClick = { host.setKeywordAlertsWatchPrivateIm(!config.watchPrivateIm) },
                    modifier = Modifier.testTag("settings_keyword_scope_private_im"),
                )
                ThemedChip(
                    label = stringResource(R.string.sound_notif_channel_group_chat_title),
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
                text = stringResource(R.string.settings_keyword_alerts_highlight_style_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val styleOptions = listOf(
                    KeywordHighlightStyle.AMBER to R.string.settings_keyword_highlight_amber,
                    KeywordHighlightStyle.PRIMARY to R.string.settings_keyword_highlight_primary,
                    KeywordHighlightStyle.TERTIARY to R.string.settings_keyword_highlight_tertiary,
                    KeywordHighlightStyle.ERROR to R.string.settings_keyword_highlight_alert,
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
                        text = stringResource(R.string.settings_keyword_alerts_preview_sender),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPreviewMatch) highlightStyle.bodyText else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "· ${stringResource(R.string.settings_keyword_alerts_preview_time)}",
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
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_keyword_alerts_choose_tone"),
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = stringResource(R.string.sound_notif_choose_tone),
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
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.sound_notif_preview),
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
                    text = stringResource(R.string.sound_notif_os_settings),
                )
            }
        }
        NotificationUnreadableToneNotice(coordinator = tonePickerCoordinator)
    }

    NotificationDndRotationGuardDialog(coordinator = tonePickerCoordinator)
}

/**
 * Compact Notification Alerts summary card in Settings showing how many of the five unified
 * background notification categories are active, navigating directly to the
 * Notification Alerts & Tones panel in [SoundScreen], and exposing Incoming Voice Call Alerts
 * and Floating Chat Bubbles controls.
 */
@Composable
internal fun NotificationsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenSoundNotifications: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    osNotificationsEnabledChecker: (Context) -> Boolean = ::isOsNotificationsEnabled,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val notifyIncomingVoiceCalls by host.notifyIncomingVoiceCalls.collectAsStateWithLifecycle()
    val notifyMissedVoiceCalls by host.notifyMissedVoiceCalls.collectAsStateWithLifecycle()
    val notifyAppUpdates by host.notifyAppUpdates.collectAsStateWithLifecycle()
    val incomingVoiceCallChannelRevision by host.incomingVoiceCallChannelRevision.collectAsStateWithLifecycle()
    val incomingVoiceCallRingtoneUri by host.incomingVoiceCallRingtoneUri.collectAsStateWithLifecycle()
    val notifyPrivateIm by host.notifyPrivateIm.collectAsStateWithLifecycle()
    val notifyVipFriendIm by host.notifyVipFriendIm.collectAsStateWithLifecycle()
    val notifyGroupChat by host.notifyGroupChat.collectAsStateWithLifecycle()
    val notifyInventoryOffers by host.notifyInventoryOffers.collectAsStateWithLifecycle()
    val notifyLindenSales by host.notifyLindenSales.collectAsStateWithLifecycle()
    val notifyWorldAlerts by host.notifyWorldAlerts.collectAsStateWithLifecycle()
    val notifyLocalChat by host.notifyLocalChat.collectAsStateWithLifecycle()
    val notifyRadarAlerts by host.notifyRadarAlerts.collectAsStateWithLifecycle()
    val notifyMcpApprovals by host.notifyMcpApprovals.collectAsStateWithLifecycle()
    val notifyEventReminders by host.notifyEventReminders.collectAsStateWithLifecycle()
    val radarAlertChatRange by host.radarAlertChatRange.collectAsStateWithLifecycle()
    val radarAlertDrawDistance by host.radarAlertDrawDistance.collectAsStateWithLifecycle()
    val radarAlertRegion by host.radarAlertRegion.collectAsStateWithLifecycle()
    val radarAlertLocalChat by host.radarAlertLocalChat.collectAsStateWithLifecycle()
    val radarAlertToast by host.radarAlertToast.collectAsStateWithLifecycle()
    val radarAlertSound by host.radarAlertSound.collectAsStateWithLifecycle()
    val friendPresenceToast by host.friendPresenceToast.collectAsStateWithLifecycle()
    val friendPresenceLocalChat by host.friendPresenceLocalChat.collectAsStateWithLifecycle()
    val friendPresenceSound by host.friendPresenceSound.collectAsStateWithLifecycle()
    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val notifyChatBubbles by host.notifyChatBubbles.collectAsStateWithLifecycle()
    val permissionVersion by host.notificationPermissionVersion.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    var postNotificationsGranted by remember(ctx, permissionVersion, lifecycleOwner) {
        mutableStateOf(isPostNotificationsPermissionGranted(ctx))
    }
    val osNotificationsEnabled = rememberOsNotificationsEnabled(
        context = ctx,
        lifecycle = lifecycleOwner.lifecycle,
        permissionVersions = host.notificationPermissionVersion,
        initialEnabled = postNotificationsGranted,
        ioDispatcher = ioDispatcher,
        checker = osNotificationsEnabledChecker,
    )
    DisposableEffect(lifecycleOwner, ctx) {
        val observer = lifecycleOwner.lifecycle.observeFutureResumes {
            postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
        }
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val activity = LocalActivity.current

    fun openAppNotificationSettings() {
        val _ = runCatching {
            val intent = buildAppNotificationSettingsIntent(ctx.packageName)
            if (ctx !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    val requestNotificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        host.onNotificationPermissionResult(granted)
        postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
        val shouldShowRationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (activity ?: ctx.findActivity())?.shouldShowRequestPermissionRationale(
                Manifest.permission.POST_NOTIFICATIONS,
            ) == true
        if (shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION.SDK_INT,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
            )
        ) {
            openAppNotificationSettings()
        }
    }

    val extraChannelStates = listOf(
        notifyIncomingVoiceCalls to stringResource(R.string.sound_notif_channel_voice_incoming_call_title),
        notifyMissedVoiceCalls to stringResource(R.string.sound_notif_channel_voice_missed_call_title),
        notifyAppUpdates to stringResource(R.string.sound_notif_channel_app_updates_title),
    )
    val totalNotificationChannels = BackgroundNotificationChannel.entries.size + extraChannelStates.size
    val activeLabels = BackgroundNotificationChannel.entries.mapNotNull { channel ->
        val enabled = when (channel) {
            BackgroundNotificationChannel.PRIVATE_IM -> notifyPrivateIm
            BackgroundNotificationChannel.VIP_FRIEND_IM -> notifyVipFriendIm
            BackgroundNotificationChannel.GROUP_CHAT -> notifyGroupChat
            BackgroundNotificationChannel.LOCAL_CHAT -> notifyLocalChat
            BackgroundNotificationChannel.INVENTORY_OFFERS -> notifyInventoryOffers
            BackgroundNotificationChannel.LINDEN_SALES -> notifyLindenSales
            BackgroundNotificationChannel.WORLD_ALERTS -> notifyWorldAlerts
            BackgroundNotificationChannel.RADAR_ALERTS -> notifyRadarAlerts
            BackgroundNotificationChannel.KEYWORD_ALERTS -> keywordAlertConfig.enabled
            BackgroundNotificationChannel.MCP_APPROVALS -> notifyMcpApprovals
            BackgroundNotificationChannel.EVENT_REMINDERS -> notifyEventReminders
        }
        if (!enabled) return@mapNotNull null
        when (channel) {
            BackgroundNotificationChannel.PRIVATE_IM -> stringResource(R.string.sound_notif_channel_private_im_title)
            BackgroundNotificationChannel.VIP_FRIEND_IM -> stringResource(R.string.notif_channel_vip_friend_im_name)
            BackgroundNotificationChannel.GROUP_CHAT -> stringResource(R.string.sound_notif_channel_group_chat_title)
            BackgroundNotificationChannel.LOCAL_CHAT -> stringResource(R.string.sound_notif_channel_local_chat_title)
            BackgroundNotificationChannel.INVENTORY_OFFERS -> stringResource(R.string.sound_notif_channel_inventory_offers_title)
            BackgroundNotificationChannel.LINDEN_SALES -> stringResource(R.string.notif_channel_linden_sales_name)
            BackgroundNotificationChannel.WORLD_ALERTS -> stringResource(R.string.sound_notif_channel_world_alerts_title)
            BackgroundNotificationChannel.RADAR_ALERTS -> stringResource(R.string.sound_notif_channel_radar_alerts_title)
            BackgroundNotificationChannel.KEYWORD_ALERTS -> stringResource(R.string.sound_notif_channel_keyword_alerts_title)
            BackgroundNotificationChannel.MCP_APPROVALS -> stringResource(R.string.sound_notif_channel_mcp_approvals_title)
            BackgroundNotificationChannel.EVENT_REMINDERS -> stringResource(R.string.notif_channel_event_reminders_name)
        }
    } + extraChannelStates.mapNotNull { (enabled, label) -> if (enabled) label else null }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)

    fun openIncomingVoiceCallChannelSettings() {
        val activeRevision = incomingVoiceCallChannelRevision
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val toneUri = incomingVoiceCallRingtoneUri
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm != null) {
                    VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        incomingRevision = activeRevision,
                        incomingToneUri = toneUri,
                    )
                }
            },
            buildIntent = {
                VoiceCallNotifications.buildIncomingChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.incomingVoiceCallChannelRevision.value
                        .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION),
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    val canRequestRuntimePermission = shouldRequestRuntimeNotificationPermission(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postNotificationsGranted,
    )
    ThemedToolPanel(
        title = stringResource(R.string.settings_notifications_panel_title),
        subtitle = if (osNotificationsEnabled) {
            pluralStringResource(
                R.plurals.settings_notifications_panel_subtitle,
                totalNotificationChannels,
                activeLabels.size,
                totalNotificationChannels,
            )
        } else {
            stringResource(R.string.settings_notifications_panel_subtitle_blocked)
        },
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_NOTIFICATIONS_PANEL_KEY),
    ) {
        if (!osNotificationsEnabled) {
            val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
            ThemedSurface(
                shape = MaterialTheme.shapes.small,
                containerColor = errorColors.container,
                border = LocalLinkpointLook.current.borderStroke(color = cs.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_notifications_blocked_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.NotificationsMuted,
                            contentDescription = null,
                            tint = errorColors.content,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_notifications_blocked_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = errorColors.content,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_notifications_blocked_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                    )
                    ThemedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canRequestRuntimePermission) {
                                host.markNotificationPermissionRequested()
                                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openAppNotificationSettings()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                            .testTag("settings_notifications_enable_button"),
                    ) {
                        Text(
                            stringResource(
                                if (canRequestRuntimePermission) {
                                    R.string.settings_notifications_allow_button
                                } else {
                                    R.string.settings_notifications_open_settings_button
                                },
                            ),
                        )
                    }
                }
            }
        }
        Text(
            text = if (activeLabels.isNotEmpty()) {
                stringResource(R.string.settings_notifications_summary_active, activeLabels.joinToString(", "))
            } else {
                stringResource(R.string.settings_notifications_summary_none)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
        Text(
            text = stringResource(R.string.settings_notifications_summary_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = SOUND_NOTIFICATIONS_PANEL_KEY
                onOpenSoundNotifications()
            },
            modifier = Modifier.testTag("settings_open_sound_notifications_button"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(
                imageVector = LinkpointIcons.Comms.Notifications,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(R.string.settings_notifications_open_sound_button))
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.settings_notify_incoming_voice_calls_title),
                summary = if (notifyIncomingVoiceCalls) {
                    stringResource(R.string.settings_notify_incoming_voice_calls_summary_on)
                } else {
                    stringResource(R.string.settings_notify_incoming_voice_calls_summary_off)
                },
                checked = notifyIncomingVoiceCalls,
                onCheckedChange = { host.setNotifyIncomingVoiceCalls(it) },
                modifier = Modifier.testTag("settings_notify_incoming_voice_calls_toggle"),
            )
            ThemedButton(
                onClick = ::openIncomingVoiceCallChannelSettings,
                modifier = Modifier.testTag("settings_notify_incoming_voice_calls_channel_button"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    stringResource(
                        R.string.settings_notification_channel_shortcut,
                        stringResource(R.string.voice_incoming_channel),
                    ),
                )
            }
        }
        ThemedSwitchRow(
            title = stringResource(R.string.settings_notify_chat_bubbles_title),
            summary = if (notifyChatBubbles) {
                stringResource(R.string.settings_notify_chat_bubbles_summary_on)
            } else {
                stringResource(R.string.settings_notify_chat_bubbles_summary_off)
            },
            checked = notifyChatBubbles,
            onCheckedChange = { host.setNotifyChatBubbles(it) },
            modifier = Modifier.testTag("settings_notify_chat_bubbles_toggle"),
        )
        ThemedHorizontalDivider()
        Text(
            text = stringResource(R.string.radar_alerts_sheet_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_chat_range_title),
            summary = stringResource(R.string.radar_alert_chat_range_desc),
            checked = radarAlertChatRange,
            onCheckedChange = { host.setRadarAlertChatRange(it) },
            modifier = Modifier.testTag("settings_radar_alert_chat_range_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_draw_distance_title),
            summary = stringResource(R.string.radar_alert_draw_distance_desc),
            checked = radarAlertDrawDistance,
            onCheckedChange = { host.setRadarAlertDrawDistance(it) },
            modifier = Modifier.testTag("settings_radar_alert_draw_distance_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_region_title),
            summary = stringResource(R.string.radar_alert_region_desc),
            checked = radarAlertRegion,
            onCheckedChange = { host.setRadarAlertRegion(it) },
            modifier = Modifier.testTag("settings_radar_alert_region_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_local_chat_title),
            checked = radarAlertLocalChat,
            onCheckedChange = { host.setRadarAlertLocalChat(it) },
            modifier = Modifier.testTag("settings_radar_alert_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_toast_title),
            checked = radarAlertToast,
            onCheckedChange = { host.setRadarAlertToast(it) },
            modifier = Modifier.testTag("settings_radar_alert_toast_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_sound_title),
            checked = radarAlertSound,
            onCheckedChange = { host.setRadarAlertSound(it) },
            modifier = Modifier.testTag("settings_radar_alert_sound_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.radar_alert_background_title),
            summary = stringResource(R.string.radar_alert_background_desc),
            checked = notifyRadarAlerts,
            onCheckedChange = { host.setNotifyRadarAlerts(it) },
            modifier = Modifier.testTag("settings_radar_alert_background_toggle"),
        )
        ThemedHorizontalDivider()
        FriendPresenceAlertsSubsection(
            toastEnabled = friendPresenceToast,
            localChatEnabled = friendPresenceLocalChat,
            soundEnabled = friendPresenceSound,
            onToastChange = host::setFriendPresenceToast,
            onLocalChatChange = host::setFriendPresenceLocalChat,
            onSoundChange = host::setFriendPresenceSound,
            testTagPrefix = "settings_friend_presence",
        )
    }
}

@Composable
internal fun FriendPresenceAlertsSubsection(
    toastEnabled: Boolean,
    localChatEnabled: Boolean,
    soundEnabled: Boolean,
    onToastChange: (Boolean) -> Unit,
    onLocalChatChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(R.string.friend_presence_alerts_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            modifier = Modifier.testTag("${testTagPrefix}_heading"),
        )
        Text(
            text = stringResource(R.string.friend_presence_alerts_desc),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = stringResource(R.string.friend_presence_toast_title),
            summary = stringResource(R.string.friend_presence_toast_desc),
            checked = toastEnabled,
            onCheckedChange = onToastChange,
            modifier = Modifier.testTag("${testTagPrefix}_toast_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.friend_presence_local_chat_title),
            summary = stringResource(R.string.friend_presence_local_chat_desc),
            checked = localChatEnabled,
            onCheckedChange = onLocalChatChange,
            modifier = Modifier.testTag("${testTagPrefix}_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.friend_presence_sound_title),
            summary = stringResource(R.string.friend_presence_sound_desc),
            checked = soundEnabled,
            onCheckedChange = onSoundChange,
            modifier = Modifier.testTag("${testTagPrefix}_sound_toggle"),
        )
        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurfaceVariant,
            shape = MaterialTheme.shapes.medium,
            useDefaultBorder = false,
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(localChatEnabled)
                .testTag("${testTagPrefix}_local_chat_preview"),
        ) {
            Text(
                text = stringResource(R.string.friend_presence_local_chat_preview),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }
    }
}

private val CONNECTION_CACHE_QUICK_PRESETS_MB = listOf(256, 512, 1024, 2048)

/**
 * Top-level Connection & Background settings panel exposing foreground UDP bandwidth cap presets,
 * disk cache quick-select chips, an advanced Cache Manager shortcut, auto-reconnect, Wi-Fi
 * keep-awake, and Android battery optimization status with ON_RESUME refresh.
 */
@Composable
internal fun ConnectionSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenCacheManager: (() -> Unit)? = null,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current

    val maxBandwidthKbps by host.maxBandwidthKbps.collectAsStateWithLifecycle()
    val cacheTotalLimitMb by host.cacheTotalLimitMb.collectAsStateWithLifecycle()
    val autoReconnect by host.autoReconnect.collectAsStateWithLifecycle()
    val keepWifiOn by host.keepWifiOn.collectAsStateWithLifecycle()
    val androidHandoffEnabled by host.androidHandoffEnabled.collectAsStateWithLifecycle()
    val localHandoffReleaseEnabled by host.localHandoffReleaseEnabled.collectAsStateWithLifecycle()
    val dataSaverMode by host.cellularDataSaverMode.collectAsStateWithLifecycle()
    val dataSaverPreset by host.cellularDataSaverPreset.collectAsStateWithLifecycle()
    val dataBudgetMb by host.cellularDataBudgetMb.collectAsStateWithLifecycle()
    val dataSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val meteredSessionBytes by host.meteredSessionBytes.collectAsStateWithLifecycle()
    val budgetWarningActive by host.cellularBudgetWarningActive.collectAsStateWithLifecycle()
    val exactAlarmSchedulerState by host.backgroundKeepaliveExactAlarmState.collectAsStateWithLifecycle()
    val proxyConfig by host.proxyConfig.collectAsStateWithLifecycle()
    var showProxySettingsSheet by rememberSaveable { mutableStateOf(false) }
    var batteryComplianceState by remember(ctx) {
        mutableStateOf(readBatteryComplianceState(ctx))
    }
    var batterySettingsUnavailable by remember(ctx) { mutableStateOf(false) }
    val showExactAlarmSetting = isExactAlarmSettingApplicable(sdkInt)
    var exactAlarmAllowed by remember(ctx, sdkInt) {
        mutableStateOf(readExactAlarmAllowed(ctx, sdkInt))
    }
    var exactAlarmSettingsUnavailable by remember(ctx) { mutableStateOf(false) }
    LaunchedEffect(exactAlarmSchedulerState.canScheduleExactAlarms, sdkInt) {
        exactAlarmAllowed = readExactAlarmAllowed(ctx, sdkInt)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx, host, sdkInt) {
        host.refreshMeteredTrafficSample()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                host.refreshMeteredTrafficSample()
                batteryComplianceState = readBatteryComplianceState(ctx)
                batterySettingsUnavailable = false
                exactAlarmAllowed = readExactAlarmAllowed(ctx, sdkInt)
                exactAlarmSettingsUnavailable = false
                host.syncBackgroundKeepalive()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONNECTIVITY, presetGroup, cs, lp)
    val reconnectSubtitle = stringResource(
        if (autoReconnect) {
            R.string.settings_connection_subtitle_reconnect_on
        } else {
            R.string.settings_connection_subtitle_reconnect_off
        },
    )
    val batterySubtitle = stringResource(
        when (batteryComplianceState) {
            BatteryComplianceState.UNRESTRICTED -> R.string.settings_connection_subtitle_battery_unrestricted
            BatteryComplianceState.OPTIMIZED -> R.string.settings_connection_subtitle_battery_optimized
            BatteryComplianceState.RESTRICTED -> R.string.settings_connection_subtitle_battery_restricted
        },
    )
    val baseSubtitle = stringResource(
        R.string.settings_connection_panel_subtitle,
        reconnectSubtitle,
        batterySubtitle,
    )
    val panelSubtitle = if (showExactAlarmSetting) {
        val exactAlarmSubtitle = stringResource(
            if (exactAlarmAllowed) {
                R.string.settings_connection_subtitle_exact_alarm_allowed
            } else {
                R.string.settings_connection_subtitle_exact_alarm_restricted
            },
        )
        stringResource(
            R.string.settings_connection_panel_subtitle,
            baseSubtitle,
            exactAlarmSubtitle,
        )
    } else {
        baseSubtitle
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_connection_panel_title),
        subtitle = panelSubtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_CONNECTION_PANEL_KEY),
    ) {
        val densityTokens = LocalLinkpointLook.current.densityTokens
        val bandwidthLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        Text(
            text = stringResource(R.string.settings_connection_max_bandwidth_title),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            for (presetKbps in Messages.BANDWIDTH_CAP_PRESETS_KBPS) {
                val formattedKbps = remember(presetKbps, bandwidthLocaleTags) {
                    LocaleFormatters.formatInteger(presetKbps)
                }
                ThemedChip(
                    label = stringResource(R.string.settings_connection_bandwidth_kbps, formattedKbps),
                    selected = maxBandwidthKbps == presetKbps,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setMaxBandwidthKbps(presetKbps) },
                    modifier = Modifier.testTag("settings_max_bandwidth_$presetKbps"),
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_connection_max_bandwidth_summary),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.settings_connection_disk_cache_title),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            for (presetMb in CONNECTION_CACHE_QUICK_PRESETS_MB) {
                val presetLabel = if (presetMb >= 1024 && presetMb % 1024 == 0) {
                    stringResource(R.string.settings_cache_size_gb, presetMb / 1024)
                } else {
                    stringResource(R.string.settings_cache_size_mb, presetMb)
                }
                ThemedChip(
                    label = presetLabel,
                    selected = cacheTotalLimitMb == presetMb,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setCacheTotalLimitMb(presetMb) },
                    modifier = Modifier.testTag("settings_connection_cache_preset_$presetMb"),
                )
            }
        }
        if (onOpenCacheManager != null) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedButton(
                onClick = onOpenCacheManager,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_open_cache_manager_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.StorageCache,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(densityTokens.compactSpacing))
                Text(stringResource(R.string.settings_connection_open_cache_manager))
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        val proxySummary = proxyRoutingStatusSummary(proxyConfig)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(MaterialTheme.shapes.small)
                .audioClickable(role = Role.Button) {
                    showProxySettingsSheet = true
                }
                .padding(vertical = 6.dp)
                .testTag("settings_proxy_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_proxy_row_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = proxySummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val (proxyBadgeBg, proxyBadgeFg) = if (proxyConfig.isAnyProxyEnabled) {
                cs.primaryContainer to cs.onPrimaryContainer
            } else {
                cs.surfaceVariant to cs.onSurfaceVariant
            }
            ThemedSurface(
                containerColor = proxyBadgeBg,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("settings_proxy_status_badge"),
            ) {
                Text(
                    text = stringResource(
                        if (proxyConfig.isAnyProxyEnabled) {
                            R.string.settings_proxy_status_badge_active
                        } else {
                            R.string.settings_proxy_status_badge_direct
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = proxyBadgeFg,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                )
            }
        }
        if (showProxySettingsSheet) {
            ProxySettingsSheet(
                host = host,
                onDismiss = { showProxySettingsSheet = false },
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(R.string.settings_connection_auto_reconnect_title),
            summary = if (autoReconnect) {
                stringResource(R.string.settings_connection_auto_reconnect_summary_on)
            } else {
                stringResource(R.string.settings_connection_auto_reconnect_summary_off)
            },
            checked = autoReconnect,
            onCheckedChange = { host.setAutoReconnect(it) },
            modifier = Modifier.testTag("settings_auto_reconnect_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_background_keep_wifi_on_title),
            summary = if (keepWifiOn) {
                stringResource(R.string.settings_background_keep_wifi_on_summary_on)
            } else {
                stringResource(R.string.settings_background_keep_wifi_on_summary_off)
            },
            checked = keepWifiOn,
            onCheckedChange = { host.setKeepWifiOn(it) },
            modifier = Modifier.testTag("settings_keep_wifi_on_toggle"),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(MaterialTheme.shapes.small)
                .audioClickable(role = Role.Button) {
                    val outcome = openBatteryOptimizationSettings(ctx)
                    batterySettingsUnavailable = outcome == BatterySettingsLaunchOutcome.UNAVAILABLE
                }
                .padding(vertical = 6.dp)
                .testTag("settings_battery_optimization_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_background_battery_opt_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> R.string.settings_background_battery_opt_unrestricted
                            BatteryComplianceState.OPTIMIZED -> R.string.settings_background_battery_opt_optimized
                            BatteryComplianceState.RESTRICTED -> R.string.settings_background_battery_opt_restricted
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val (badgeContainerColor, badgeContentColor) = when (batteryComplianceState) {
                BatteryComplianceState.UNRESTRICTED -> cs.primaryContainer to cs.onPrimaryContainer
                BatteryComplianceState.OPTIMIZED -> cs.surfaceVariant to cs.onSurfaceVariant
                BatteryComplianceState.RESTRICTED -> cs.errorContainer to cs.onErrorContainer
            }
            ThemedSurface(
                containerColor = badgeContainerColor,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("settings_battery_optimization_badge"),
            ) {
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> R.string.settings_background_battery_opt_badge_unrestricted
                            BatteryComplianceState.OPTIMIZED -> R.string.settings_background_battery_opt_badge_optimized
                            BatteryComplianceState.RESTRICTED -> R.string.settings_background_battery_opt_badge_restricted
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContentColor,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                )
            }
        }
        if (batterySettingsUnavailable) {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.settings_background_battery_opt_unavailable),
                tone = StatusBadgeTone.WARNING,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_battery_optimization_unavailable_notice"),
            )
        }
        if (showExactAlarmSetting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .clip(MaterialTheme.shapes.small)
                    .audioClickable(role = Role.Button) {
                        val outcome = openExactAlarmPermissionSettings(ctx, sdkInt)
                        exactAlarmSettingsUnavailable = outcome == ExactAlarmSettingsLaunchOutcome.UNAVAILABLE
                    }
                    .padding(vertical = 6.dp)
                    .testTag("settings_exact_alarm_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_background_exact_alarm_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                R.string.settings_background_exact_alarm_allowed
                            } else {
                                R.string.settings_background_exact_alarm_restricted
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                val (alarmBadgeContainerColor, alarmBadgeContentColor) = if (exactAlarmAllowed) {
                    cs.primaryContainer to cs.onPrimaryContainer
                } else {
                    cs.errorContainer to cs.onErrorContainer
                }
                ThemedSurface(
                    containerColor = alarmBadgeContainerColor,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("settings_exact_alarm_badge"),
                ) {
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                R.string.settings_background_exact_alarm_badge_allowed
                            } else {
                                R.string.settings_background_exact_alarm_badge_restricted
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = alarmBadgeContentColor,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            if (exactAlarmSettingsUnavailable) {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.settings_background_exact_alarm_unavailable),
                    tone = StatusBadgeTone.WARNING,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_exact_alarm_unavailable_notice"),
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_android_handoff_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.settings_connection_handoff_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_connection_handoff_enabled_title),
                summary = if (androidHandoffEnabled) {
                    stringResource(R.string.settings_connection_handoff_enabled_summary_on)
                } else {
                    stringResource(R.string.settings_connection_handoff_enabled_summary_off)
                },
                checked = androidHandoffEnabled,
                onCheckedChange = { host.setAndroidHandoffEnabled(it) },
                modifier = Modifier.testTag("settings_android_handoff_toggle"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_connection_handoff_local_release_title),
                summary = if (localHandoffReleaseEnabled) {
                    stringResource(R.string.settings_connection_handoff_local_release_summary_on)
                } else {
                    stringResource(R.string.settings_connection_handoff_local_release_summary_off)
                },
                checked = localHandoffReleaseEnabled,
                onCheckedChange = { host.setLocalHandoffReleaseEnabled(it) },
                enabled = androidHandoffEnabled,
                modifier = Modifier.testTag("settings_local_handoff_release_toggle"),
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_cellular_data_saver_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.settings_cellular_data_saver_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedSurface(
                    containerColor = if (dataSaverActive) cs.primaryContainer else cs.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("settings_cellular_data_saver_status_badge"),
                ) {
                    Text(
                        text = if (dataSaverActive) {
                            stringResource(R.string.settings_cellular_data_saver_badge_active)
                        } else {
                            stringResource(R.string.settings_cellular_data_saver_badge_standby)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dataSaverActive) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.settings_cellular_data_saver_summary),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverMode.entries.map { mode ->
                    val modeLabel = when (mode) {
                        CellularDataSaverMode.OFF -> stringResource(R.string.settings_cellular_data_saver_mode_off)
                        CellularDataSaverMode.AUTO_ON_METERED -> stringResource(R.string.settings_cellular_data_saver_mode_auto)
                        CellularDataSaverMode.ALWAYS_ON -> stringResource(R.string.settings_cellular_data_saver_mode_always)
                    }
                    ThemedSegmentedOption(
                        value = mode,
                        label = modeLabel,
                        testTag = "settings_cellular_mode_${mode.key}",
                    )
                },
                selectedValue = dataSaverMode,
                onSelect = { host.setCellularDataSaverMode(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = stringResource(R.string.settings_cellular_data_saver_preset_title),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverPreset.entries.map { preset ->
                    val presetLabel = when (preset) {
                        CellularDataSaverPreset.BALANCED -> stringResource(R.string.settings_cellular_data_saver_preset_balanced)
                        CellularDataSaverPreset.STRICT -> stringResource(R.string.settings_cellular_data_saver_preset_strict)
                    }
                    ThemedSegmentedOption(
                        value = preset,
                        label = presetLabel,
                        testTag = "settings_cellular_preset_${preset.key}",
                    )
                },
                selectedValue = dataSaverPreset,
                onSelect = { host.setCellularDataSaverPreset(it) },
                role = Role.RadioButton,
                compact = true,
            )
            val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
            val sessionMbText = remember(meteredSessionBytes, activeLocaleTags) {
                LocaleFormatters.formatDecimal(
                    CellularDataSaverPolicy.bytesToMegabytes(meteredSessionBytes),
                    decimals = 1,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.settings_cellular_data_saver_usage_label, sessionMbText),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_cellular_session_usage"),
                )
                ThemedButton(
                    onClick = { host.resetMeteredSessionTraffic() },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.testTag("settings_cellular_usage_reset"),
                ) {
                    Text(stringResource(R.string.settings_cellular_data_saver_usage_reset))
                }
            }
            Text(
                text = stringResource(R.string.settings_cellular_data_saver_budget_title),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (optionMb in CellularDataSaverPolicy.BUDGET_OPTIONS_MB) {
                    val budgetLabel = if (optionMb == 0) {
                        stringResource(R.string.settings_cellular_data_saver_budget_off)
                    } else {
                        stringResource(R.string.settings_cellular_data_saver_budget_mb, optionMb)
                    }
                    ThemedChip(
                        label = budgetLabel,
                        selected = dataBudgetMb == optionMb,
                        accent = panelAccent,
                        role = Role.RadioButton,
                        onClick = { host.setCellularDataBudgetMb(optionMb) },
                        modifier = Modifier.testTag("settings_cellular_budget_$optionMb"),
                    )
                }
            }
            if (budgetWarningActive && dataBudgetMb > 0) {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.settings_cellular_data_saver_budget_warning,
                        sessionMbText,
                        dataBudgetMb,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_cellular_budget_warning"),
                )
            }
        }
    }
}

internal fun evaluateOsNotificationsEnabled(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    areNotificationsEnabled: Boolean,
): Boolean = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
    postNotificationsGranted && areNotificationsEnabled
} else {
    areNotificationsEnabled
}

internal fun shouldRequestRuntimeNotificationPermission(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !postNotificationsGranted

internal fun shouldOpenNotificationSettingsAfterDenial(
    sdkInt: Int,
    granted: Boolean,
    shouldShowRationale: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !shouldShowRationale

internal fun buildAppNotificationSettingsIntent(packageName: String): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
}

private fun isPostNotificationsPermissionGranted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    context.checkSelfPermission(
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED

@Composable
internal fun rememberOsNotificationsEnabled(
    context: Context,
    lifecycle: Lifecycle,
    permissionVersions: StateFlow<Int>,
    initialEnabled: Boolean,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    checker: (Context) -> Boolean = ::isOsNotificationsEnabled,
): Boolean {
    val appContext = remember(context) { context.applicationContext ?: context }
    val currentChecker by rememberUpdatedState(checker)
    // Refresh events belong to one long-lived producer, not to recomposition keys.
    // The permission result already increments permissionVersions; its launcher
    // must not also schedule another query. The resume counter and the last
    // checked pair live outside the effect: an effect restart (for example on
    // pause) replays the current pair, and that replay must not schedule a
    // second OS check or reset the retained result to initialEnabled. Only a
    // future resume or a new permission version is a new pair.
    val resumes = remember(lifecycle) { MutableStateFlow(0L) }
    DisposableEffect(lifecycle) {
        val observer = lifecycle.observeFutureResumes { resumes.value += 1 }
        onDispose { lifecycle.removeObserver(observer) }
    }
    var enabled by remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf(initialEnabled)
    }
    val lastChecked = remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf<Pair<Int, Long>?>(null)
    }
    LaunchedEffect(appContext, lifecycle, permissionVersions, ioDispatcher) {
        combine(permissionVersions, resumes) { permission, resume -> permission to resume }
            .collectLatest { pair ->
                if (lastChecked.value == pair) return@collectLatest
                lastChecked.value = pair
                val check = currentChecker
                enabled = withContext(ioDispatcher) { check(appContext) }
            }
    }
    return enabled
}

/**
 * Ignore lifecycle catch-up (synchronous or deferred) while already resumed; require an
 * [Lifecycle.Event.ON_PAUSE] transition before firing on a subsequent [Lifecycle.Event.ON_RESUME].
 * The panel's initial check already covers the current permission/OS state.
 */
internal fun Lifecycle.observeFutureResumes(onResume: () -> Unit): LifecycleEventObserver {
    var readyForNextResume = !currentState.isAtLeast(Lifecycle.State.RESUMED)
    var observingLiveEvents = false
    val observer = LifecycleEventObserver { _, event ->
        if (!observingLiveEvents) return@LifecycleEventObserver
        when (event) {
            Lifecycle.Event.ON_PAUSE -> readyForNextResume = true

            Lifecycle.Event.ON_RESUME -> {
                if (readyForNextResume) {
                    readyForNextResume = false
                    onResume()
                }
            }

            else -> Unit
        }
    }
    addObserver(observer)
    observingLiveEvents = true
    return observer
}

private fun isOsNotificationsEnabled(context: Context): Boolean {
    val postGranted = isPostNotificationsPermissionGranted(context)
    val nm = context.getSystemService(NotificationManager::class.java)
    val nmEnabled = runCatching { nm?.areNotificationsEnabled() ?: true }.getOrDefault(true)
    return evaluateOsNotificationsEnabled(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postGranted,
        areNotificationsEnabled = nmEnabled,
    )
}

internal enum class BatteryComplianceState {
    UNRESTRICTED,
    OPTIMIZED,
    RESTRICTED,
}

internal enum class BatterySettingsLaunchOutcome {
    OPENED_BATTERY_OPTIMIZATION_LIST,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

internal enum class ExactAlarmSettingsLaunchOutcome {
    OPENED_EXACT_ALARM_SETTINGS,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

internal fun isExactAlarmSettingApplicable(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

internal fun readExactAlarmAllowed(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = EventReminderScheduler.canScheduleExactAlarms(context, sdkInt)

/**
 * Opens package-scoped Android Alarms & reminders settings on API 31+, falling back to
 * Linkpoint's App Info screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM
 * omits or fails to resolve [Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM].
 */
internal fun openExactAlarmPermissionSettings(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): ExactAlarmSettingsLaunchOutcome {
    val primary = EventReminderScheduler.buildExactAlarmSettingsIntent(context, sdkInt).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (primary.resolveActivity(context.packageManager) != null && runCatching { context.startActivity(primary) }.isSuccess) {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            primary.action == Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
        ) {
            ExactAlarmSettingsLaunchOutcome.OPENED_EXACT_ALARM_SETTINGS
        } else {
            ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
        }
    }
    if (primary.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
        fallback.resolveActivity(context.packageManager) != null &&
        runCatching { context.startActivity(fallback) }.isSuccess
    ) {
        return ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return ExactAlarmSettingsLaunchOutcome.UNAVAILABLE
}

internal fun classifyBatteryComplianceState(
    isIgnoringBatteryOptimizations: Boolean,
    isBackgroundRestricted: Boolean,
    isStandbyBucketRestricted: Boolean = false,
): BatteryComplianceState = when {
    isIgnoringBatteryOptimizations -> BatteryComplianceState.UNRESTRICTED
    isBackgroundRestricted || isStandbyBucketRestricted -> BatteryComplianceState.RESTRICTED
    else -> BatteryComplianceState.OPTIMIZED
}

internal fun readBatteryComplianceState(context: Context): BatteryComplianceState {
    val powerManager = context.getSystemService(PowerManager::class.java)
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val usageStatsManager = context.getSystemService(UsageStatsManager::class.java)
    val ignoringBatteryOptimizations = runCatching {
        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)
    val backgroundRestricted = runCatching {
        activityManager?.isBackgroundRestricted == true
    }.getOrDefault(false)
    val standbyBucketRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            val bucket = usageStatsManager?.appStandbyBucket
            bucket != null && bucket >= UsageStatsManager.STANDBY_BUCKET_RESTRICTED
        }.getOrDefault(false)
    } else {
        false
    }
    return classifyBatteryComplianceState(
        isIgnoringBatteryOptimizations = ignoringBatteryOptimizations,
        isBackgroundRestricted = backgroundRestricted,
        isStandbyBucketRestricted = standbyBucketRestricted,
    )
}

internal fun buildBatteryOptimizationSettingsIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

internal fun launchBatterySettingsWithFallback(
    resolvePrimary: () -> Boolean,
    startPrimary: () -> Unit,
    resolveFallback: () -> Boolean,
    startFallback: () -> Unit,
): BatterySettingsLaunchOutcome {
    if (resolvePrimary() && runCatching { startPrimary() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_BATTERY_OPTIMIZATION_LIST
    }
    if (resolveFallback() && runCatching { startFallback() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return BatterySettingsLaunchOutcome.UNAVAILABLE
}

/**
 * Opens Android's battery optimization list, falling back to Linkpoint's package-scoped App Info
 * screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM omits or fails to launch
 * [Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS].
 */
internal fun openBatteryOptimizationSettings(context: Context): BatterySettingsLaunchOutcome {
    val primary = buildBatteryOptimizationSettingsIntent().apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return launchBatterySettingsWithFallback(
        resolvePrimary = { primary.resolveActivity(context.packageManager) != null },
        startPrimary = { context.startActivity(primary) },
        resolveFallback = { fallback.resolveActivity(context.packageManager) != null },
        startFallback = { context.startActivity(fallback) },
    )
}
