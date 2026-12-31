package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.LiveSetSupporterEntry
import app.linkpoint.viewer.PerformanceDeckFeedback
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostPerformanceDeckController
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.BuiltInHostCuePreset
import app.linkpoint.viewer.data.HostCueMacro
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.delay
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Dedicated DJ booth and club host Performance Deck styled with [ThemedToolPanel],
 * [ThemedHudChip], and [ThemedButton].
 */
@Composable
fun PerformanceDeckScreen(host: ViewerHost) {
    DisposableEffect(host) {
        host.onPerformanceDeckPanelOpened()
        onDispose { host.onPerformanceDeckPanelClosed() }
    }
    val deckState by host.performanceDeckState.collectAsStateWithLifecycle()
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val bookmarks by host.parcelAudio.bookmarks.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()

    val hideLocation = privacyShield.effectiveHideLocation(rlvaEnabled && !host.session.rlva.canShowLocation())
    val canManageParcel = connState == ConnectionState.CONNECTED && host.session.canManageParcel(parcel)
    val channelZeroBlockedByRlva = deckState.config.announceChannel == 0 && !host.session.rlva.canSendChat(0)
    val density = LocalLinkpointLook.current.densityTokens

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(deckState.isSetActive, deckState.setStartedAtMs) {
        nowMs = System.currentTimeMillis()
        while (deckState.isSetActive) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val defaultTrackTemplate = stringResource(ViewerResourceBridge.stringResByName("performance_deck_default_track_template", "Now Playing: {track} — {station}"))
    val defaultThankYouTemplate = stringResource(ViewerResourceBridge.stringResByName("performance_deck_default_thank_you_template", "Thank you {supporter} for the L\$ {amount} tip!"))
    val resolvedTrackTemplate = deckState.config.trackTemplate.ifBlank { defaultTrackTemplate }
    val resolvedThankYouTemplate = deckState.config.thankYouTemplate.ifBlank { defaultThankYouTemplate }

    var showAnnouncerSettings by remember { mutableStateOf(false) }
    var channelDraft by remember(deckState.config.announceChannel) {
        mutableStateOf(deckState.config.announceChannel.toString())
    }
    var cooldownDraft by remember(deckState.config.cooldownSeconds) {
        mutableStateOf(deckState.config.cooldownSeconds.toString())
    }
    var trackTemplateDraft by remember(deckState.config.trackTemplate, defaultTrackTemplate) {
        mutableStateOf(resolvedTrackTemplate)
    }
    var thankTemplateDraft by remember(deckState.config.thankYouTemplate, defaultThankYouTemplate) {
        mutableStateOf(resolvedThankYouTemplate)
    }

    var editingCueId by remember { mutableStateOf<String?>(null) }
    var cueLabelDraft by remember { mutableStateOf("") }
    var cueMessageDraft by remember { mutableStateOf("") }

    val selectedBookmark = remember(bookmarks, deckState.selectedBookmarkId) {
        bookmarks.firstOrNull { it.id == deckState.selectedBookmarkId } ?: bookmarks.firstOrNull()
    }

    val venueSubtitle = when {
        hideLocation -> stringResource(FeatureWorldToolsR.string.performance_deck_location_hidden)
        !parcel?.name.isNullOrBlank() -> parcel?.name.orEmpty()
        else -> "—"
    }

    val startedAtMs = deckState.setStartedAtMs
    val elapsedSeconds = if (deckState.isSetActive && startedAtMs != null) {
        ((nowMs - startedAtMs).coerceAtLeast(0L) / 1_000L)
    } else {
        0L
    }
    val setToggleLabel = if (deckState.isSetActive) {
        stringResource(FeatureWorldToolsR.string.performance_deck_end_set_timer, formatElapsedDuration(elapsedSeconds))
    } else {
        stringResource(FeatureWorldToolsR.string.performance_deck_start_set)
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        ResponsiveLazyColumn(
            modifier = Modifier.fillMaxSize(),
            listModifier = Modifier.testTag("performance_deck_screen"),
            widthPolicy = PanelContentWidthPolicy.READING,
            applyShellOverlayBottomPadding = true,
        ) {
            item(key = "set_header") {
                ThemedToolPanel(
                    title = stringResource(FeatureWorldToolsR.string.performance_deck_title),
                    subtitle = venueSubtitle,
                    modifier = Modifier.testTag("performance_deck_set_header_panel"),
                    accentColor = if (deckState.isSetActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                    headerActions = {
                        ThemedChip(
                            label = setToggleLabel,
                            icon = if (deckState.isSetActive) {
                                LinkpointIcons.Status.PresenceOnline
                            } else {
                                LinkpointIcons.Media.Play
                            },
                            active = deckState.isSetActive,
                            checked = deckState.isSetActive,
                            onClick = { host.togglePerformanceSetActive() },
                            modifier = Modifier.testTag("performance_deck_set_toggle"),
                        )
                    },
                    showBody = channelZeroBlockedByRlva || deckState.lastFeedback != null,
                ) {
                    if (channelZeroBlockedByRlva) {
                        ThemedInlineStatusBanner(
                            message = stringResource(FeatureWorldToolsR.string.performance_deck_rlva_chat_blocked),
                            tone = StatusBadgeTone.WARNING,
                            icon = LinkpointIcons.Status.Warning,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("performance_deck_rlva_banner"),
                        )
                    }
                    deckState.lastFeedback?.let { feedback ->
                        val (message, tone) = resolveFeedbackBanner(feedback)
                        ThemedInlineStatusBanner(
                            message = message,
                            tone = tone,
                            icon = LinkpointIcons.Status.Info,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("performance_deck_feedback_banner"),
                        )
                    }
                }
            }

            item(key = "now_playing_announcer") {
                val trackTitle = deckState.currentTrackTitle?.takeIf { it.isNotBlank() } ?: "—"
                val stationName = deckState.currentStation?.takeIf { it.isNotBlank() }
                    ?: stringResource(FeatureWorldToolsR.string.performance_deck_no_station)
                val streamLive = audioState.music == StreamStatus.PLAYING || !deckState.currentTrackTitle.isNullOrBlank()

                ThemedToolPanel(
                    title = stringResource(FeatureWorldToolsR.string.performance_deck_now_playing_title),
                    subtitle = if (streamLive) {
                        stringResource(ViewerResourceBridge.stringResByName("performance_deck_status_live", "Live"))
                    } else {
                        stringResource(FeatureWorldToolsR.string.performance_deck_status_idle)
                    },
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("performance_deck_announcer_panel"),
                    headerActions = {
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.performance_deck_announcer_settings),
                            icon = LinkpointIcons.System.Sliders,
                            active = showAnnouncerSettings,
                            checked = showAnnouncerSettings,
                            onClick = { showAnnouncerSettings = !showAnnouncerSettings },
                            modifier = Modifier.testTag("performance_deck_announcer_settings_toggle"),
                        )
                    },
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                    ) {
                        Text(
                            text = trackTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("performance_deck_track_title"),
                        )
                        Text(
                            text = stationName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("performance_deck_station_name"),
                        )
                    }

                    ThemedSwitchRow(
                        title = stringResource(FeatureWorldToolsR.string.performance_deck_auto_announce_title),
                        summary = stringResource(
                            FeatureWorldToolsR.string.performance_deck_auto_announce_summary,
                            deckState.config.announceChannel,
                            deckState.config.cooldownSeconds,
                        ),
                        checked = deckState.config.autoAnnounceEnabled,
                        onCheckedChange = { enabled -> host.setPerformanceAutoAnnounce(enabled) },
                        modifier = Modifier.testTag("performance_deck_auto_announce_switch"),
                    )

                    if (showAnnouncerSettings) {
                        ThemedHorizontalDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("performance_deck_announcer_settings_panel"),
                            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        ) {
                            AdaptiveCompactActionRow(
                                spacing = density.itemSpacing,
                                primaryAction = { fieldModifier ->
                                    ThemedTextField(
                                        value = channelDraft,
                                        onValueChange = { raw -> channelDraft = raw.filter { it.isDigit() }.take(8) },
                                        label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_channel_label)) },
                                        singleLine = true,
                                        modifier = fieldModifier.testTag("performance_deck_channel_input"),
                                    )
                                },
                                secondaryAction = { fieldModifier ->
                                    ThemedTextField(
                                        value = cooldownDraft,
                                        onValueChange = { raw -> cooldownDraft = raw.filter { it.isDigit() }.take(3) },
                                        label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_cooldown_label)) },
                                        singleLine = true,
                                        modifier = fieldModifier.testTag("performance_deck_cooldown_input"),
                                    )
                                },
                            )
                            ThemedTextField(
                                value = trackTemplateDraft,
                                onValueChange = { trackTemplateDraft = it },
                                label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_track_template_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("performance_deck_track_template_input"),
                            )
                            ThemedTextField(
                                value = thankTemplateDraft,
                                onValueChange = { thankTemplateDraft = it },
                                label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_thank_template_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("performance_deck_thank_template_input"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(FeatureWorldToolsR.string.performance_deck_notif_summary_title),
                                summary = stringResource(FeatureWorldToolsR.string.performance_deck_notif_summary_desc),
                                checked = deckState.config.showNotificationSummary,
                                onCheckedChange = { enabled -> host.setPerformanceNotificationSummary(enabled) },
                                modifier = Modifier.testTag("performance_deck_notif_summary_switch"),
                            )
                            ThemedButton(
                                onClick = {
                                    val parsedChannel = channelDraft.toIntOrNull()
                                        ?: PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL
                                    val parsedCooldown = cooldownDraft.toIntOrNull()
                                        ?: PerformanceDeckConfig.DEFAULT_COOLDOWN_SECONDS
                                    val trackToSave = if (trackTemplateDraft.trim() == defaultTrackTemplate.trim()) {
                                        PerformanceDeckConfig.DEFAULT_TRACK_TEMPLATE
                                    } else {
                                        trackTemplateDraft
                                    }
                                    val thankToSave = if (thankTemplateDraft.trim() == defaultThankYouTemplate.trim()) {
                                        PerformanceDeckConfig.DEFAULT_THANK_YOU_TEMPLATE
                                    } else {
                                        thankTemplateDraft
                                    }
                                    host.setPerformanceAnnounceChannel(parsedChannel)
                                    host.setPerformanceCooldownSeconds(parsedCooldown)
                                    host.setPerformanceTrackTemplate(trackToSave)
                                    host.setPerformanceThankYouTemplate(thankToSave)
                                    showAnnouncerSettings = false
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("performance_deck_save_settings_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.performance_deck_save_settings))
                            }
                        }
                    }

                    ThemedButton(
                        onClick = { val _ = host.announceCurrentTrackNow() },
                        enabled = !deckState.currentTrackTitle.isNullOrBlank() && !channelZeroBlockedByRlva,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("performance_deck_announce_now_btn"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.performance_deck_announce_now))
                    }
                }
            }

            item(key = "live_set_tip_jar") {
                val formattedTotal = stringResource(
                    ViewerResourceBridge.stringResByName("performance_deck_linden_amount", "L\$ %1\$s"),
                    LocaleFormatters.formatInteger(deckState.totalTipsLinden, locale = activeLocale),
                )
                val tipCountLabel = pluralStringResource(
                    ViewerResourceBridge.pluralResByName("performance_deck_tip_count", "%1\$d tip", "%1\$d tips"),
                    deckState.tipCount,
                    deckState.tipCount,
                )

                ThemedToolPanel(
                    title = stringResource(FeatureWorldToolsR.string.performance_deck_tip_jar_title),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.testTag("performance_deck_tip_jar_panel"),
                    headerActions = {
                        ThemedButton(
                            onClick = { host.resetPerformanceTipJar() },
                            enabled = deckState.tipCount > 0 || deckState.totalTipsLinden > 0,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("performance_deck_tip_reset_btn"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.performance_deck_tip_reset))
                        }
                    },
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                        itemVerticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            text = formattedTotal,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.testTag("performance_deck_tip_total"),
                        )
                        Text(
                            text = tipCountLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("performance_deck_tip_count"),
                        )
                    }

                    if (deckState.supporters.isEmpty()) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.performance_deck_tip_jar_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("performance_deck_tip_jar_empty"),
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        ) {
                            deckState.supporters.forEachIndexed { index, supporter ->
                                if (index > 0) {
                                    ThemedHorizontalDivider()
                                }
                                SupporterTipRow(
                                    supporter = supporter,
                                    nowMs = nowMs,
                                    locale = activeLocale,
                                    thankEnabled = !channelZeroBlockedByRlva,
                                    onThank = { val _ = host.thankPerformanceSupporter(supporter.noticeId) },
                                )
                            }
                        }
                    }
                }
            }

            item(key = "host_cue_pad") {
                val cues = deckState.config.cueMacros
                val defaultCueLabels = BuiltInHostCuePreset.entries.associateWith { preset ->
                    stringResource(preset.labelRes())
                }
                val defaultCueMessages = BuiltInHostCuePreset.entries.associateWith { preset ->
                    stringResource(preset.messageRes())
                }
                val resolvedLabelsById = cues.associate { cue ->
                    cue.id to (cue.label.takeIf { it.isNotBlank() } ?: cue.preset?.let(defaultCueLabels::get).orEmpty())
                }
                val resolvedMessagesById = cues.associate { cue ->
                    cue.id to (cue.message.takeIf { it.isNotBlank() } ?: cue.preset?.let(defaultCueMessages::get).orEmpty())
                }

                ThemedToolPanel(
                    title = stringResource(FeatureWorldToolsR.string.performance_deck_cue_pad_title),
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("performance_deck_cue_pad_panel"),
                    headerActions = {
                        ThemedChip(
                            label = if (editingCueId != null) {
                                stringResource(FeatureWorldToolsR.string.performance_deck_done)
                            } else {
                                stringResource(FeatureWorldToolsR.string.performance_deck_edit_cues)
                            },
                            icon = LinkpointIcons.Action.Edit,
                            active = editingCueId != null,
                            checked = editingCueId != null,
                            onClick = {
                                if (editingCueId != null) {
                                    editingCueId = null
                                } else {
                                    val first = cues.firstOrNull()
                                    if (first != null) {
                                        editingCueId = first.id
                                        cueLabelDraft = resolvedLabelsById[first.id].orEmpty()
                                        cueMessageDraft = resolvedMessagesById[first.id].orEmpty()
                                    }
                                }
                            },
                            modifier = Modifier.testTag("performance_deck_cue_edit_toggle"),
                        )
                    },
                ) {
                    HostCuePadGrid(
                        cues = cues,
                        resolvedLabelsById = resolvedLabelsById,
                        editingCueId = editingCueId,
                        chatEnabled = !channelZeroBlockedByRlva,
                        onCueTap = { cue ->
                            if (editingCueId != null) {
                                editingCueId = cue.id
                                cueLabelDraft = resolvedLabelsById[cue.id].orEmpty()
                                cueMessageDraft = resolvedMessagesById[cue.id].orEmpty()
                            } else {
                                val _ = host.triggerPerformanceCueMacro(cue.id)
                            }
                        },
                    )
                    val activeEditId = editingCueId
                    if (activeEditId != null) {
                        ThemedHorizontalDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("performance_deck_cue_editor"),
                            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        ) {
                            ThemedTextField(
                                value = cueLabelDraft,
                                onValueChange = { cueLabelDraft = it },
                                label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_cue_label_field)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("performance_deck_cue_label_input"),
                            )
                            ThemedTextField(
                                value = cueMessageDraft,
                                onValueChange = { cueMessageDraft = it },
                                label = { Text(stringResource(FeatureWorldToolsR.string.performance_deck_cue_message_field)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("performance_deck_cue_message_input"),
                            )
                            ThemedButton(
                                onClick = {
                                    val editingCue = cues.firstOrNull { it.id == activeEditId }
                                    val defaultLabel = editingCue?.preset?.let(defaultCueLabels::get)
                                    val defaultMessage = editingCue?.preset?.let(defaultCueMessages::get)
                                    val labelToSave = if (defaultLabel != null && cueLabelDraft.trim() == defaultLabel.trim()) {
                                        ""
                                    } else {
                                        cueLabelDraft
                                    }
                                    val messageToSave = if (defaultMessage != null && cueMessageDraft.trim() == defaultMessage.trim()) {
                                        ""
                                    } else {
                                        cueMessageDraft
                                    }
                                    host.updatePerformanceCueMacro(
                                        cueId = activeEditId,
                                        label = labelToSave,
                                        message = messageToSave,
                                    )
                                    editingCueId = null
                                },
                                enabled = cueLabelDraft.isNotBlank() && cueMessageDraft.isNotBlank(),
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("performance_deck_cue_save_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.performance_deck_save_cue))
                            }
                        }
                    }
                }
            }

            item(key = "venue_stream_switcher") {
                VenueStreamSwitcherPanel(
                    bookmarks = bookmarks,
                    selectedBookmark = selectedBookmark,
                    activeStationLabel = deckState.currentStation?.takeIf { it.isNotBlank() } ?: "—",
                    canManageParcel = canManageParcel,
                    onSelectBookmark = { bookmark -> host.selectPerformanceBookmark(bookmark.id) },
                    onPlayLocally = { bookmark -> val _ = host.playPerformanceBookmarkLocally(bookmark) },
                    onPushToParcel = { bookmark -> val _ = host.pushPerformanceBookmarkToParcel(bookmark) },
                )
            }
        }
    }
}

@Composable
private fun SupporterTipRow(
    supporter: LiveSetSupporterEntry,
    nowMs: Long,
    locale: Locale,
    thankEnabled: Boolean,
    onThank: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val elapsedMinutes = ((nowMs - supporter.timestampMs).coerceAtLeast(0L) / 60_000L).toInt()
    val relativeTime = if (elapsedMinutes <= 0) {
        stringResource(FeatureWorldToolsR.string.performance_deck_time_just_now)
    } else {
        stringResource(FeatureWorldToolsR.string.performance_deck_time_minutes_ago, elapsedMinutes)
    }
    val supporterDisplayName = supporter.supporterName.takeIf { it.isNotBlank() }
        ?: stringResource(ViewerResourceBridge.stringResByName("performance_deck_resident_fallback", "Resident"))
    val amountAndTime = stringResource(
        ViewerResourceBridge.stringResByName("performance_deck_supporter_meta", "L\$ %1\$s · %2\$s"),
        LocaleFormatters.formatInteger(supporter.amount, locale = locale),
        relativeTime,
    )

    AdaptiveCompactEntityHeader(
        modifier = Modifier.testTag("performance_deck_supporter_row_${supporter.noticeId}"),
        horizontalSpacing = density.itemSpacing,
        verticalSpacing = density.itemSpacing,
        title = {
            Text(
                text = supporterDisplayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = amountAndTime,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            val thankStateDescription = stringResource(
                if (supporter.thanked) {
                    FeatureWorldToolsR.string.performance_deck_thanked_action
                } else {
                    FeatureWorldToolsR.string.performance_deck_thank_action
                },
            )
            ThemedButton(
                onClick = onThank,
                enabled = thankEnabled,
                variant = if (supporter.thanked) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { stateDescription = thankStateDescription }
                    .testTag("performance_deck_thank_btn_${supporter.noticeId}"),
            ) {
                Text(
                    text = if (supporter.thanked) {
                        stringResource(FeatureWorldToolsR.string.performance_deck_thanked_action)
                    } else {
                        stringResource(FeatureWorldToolsR.string.performance_deck_thank_action)
                    },
                )
            }
        },
    )
}

@Composable
private fun HostCuePadGrid(
    cues: List<HostCueMacro>,
    resolvedLabelsById: Map<String, String>,
    editingCueId: String?,
    chatEnabled: Boolean,
    onCueTap: (HostCueMacro) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    AdaptiveTileGrid(
        items = cues,
        minColumnWidth = 168.dp,
        maxColumns = 4,
        horizontalSpacing = density.itemSpacing,
        verticalSpacing = density.itemSpacing,
        modifier = Modifier.fillMaxWidth(),
    ) { cue, itemModifier ->
        val isEditingThis = editingCueId == cue.id
        val resolvedLabel = resolvedLabelsById[cue.id] ?: cue.label
        val cueStateDescription = if (isEditingThis) {
            stringResource(FeatureWorldToolsR.string.performance_deck_edit_cues)
        } else {
            resolvedLabel
        }
        ThemedButton(
            onClick = { onCueTap(cue) },
            enabled = editingCueId != null || chatEnabled,
            variant = if (isEditingThis) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { stateDescription = cueStateDescription }
                .testTag("performance_deck_cue_btn_${cue.id}"),
        ) {
            Text(
                text = resolvedLabel,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VenueStreamSwitcherPanel(
    bookmarks: List<StreamBookmark>,
    selectedBookmark: StreamBookmark?,
    activeStationLabel: String,
    canManageParcel: Boolean,
    onSelectBookmark: (StreamBookmark) -> Unit,
    onPlayLocally: (StreamBookmark) -> Unit,
    onPushToParcel: (StreamBookmark) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.performance_deck_stream_switcher_title),
        subtitle = activeStationLabel,
        accentColor = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.testTag("performance_deck_stream_switcher_panel"),
    ) {
        if (bookmarks.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.performance_deck_bookmarks_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("performance_deck_bookmarks_empty"),
            )
        } else {
            LinkpointHorizontalScrollStrip(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                bookmarks.forEach { bookmark ->
                    val isSelected = selectedBookmark?.id == bookmark.id
                    ThemedChip(
                        label = bookmark.label,
                        icon = LinkpointIcons.Media.AudioStream,
                        selected = isSelected,
                        onClick = { onSelectBookmark(bookmark) },
                        modifier = Modifier.testTag("performance_deck_bookmark_chip_${bookmark.id}"),
                    )
                }
            }

            if (!canManageParcel) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.performance_deck_parcel_readonly_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("performance_deck_parcel_readonly_notice"),
                )
            }

            val target = selectedBookmark
            val validTargetUrl = target != null && ViewerHostPerformanceDeckController.isValidParcelStreamUrl(target.url)

            ThemedFlowActionRow {
                ThemedButton(
                    onClick = { if (target != null) onPlayLocally(target) },
                    enabled = validTargetUrl,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("performance_deck_play_local_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.performance_deck_play_local))
                }
            }

            ThemedButton(
                onClick = { if (target != null) onPushToParcel(target) },
                enabled = canManageParcel && validTargetUrl,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("performance_deck_push_parcel_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.performance_deck_push_to_parcel))
            }
        }
    }
}

@Composable
private fun resolveFeedbackBanner(feedback: PerformanceDeckFeedback): Pair<String, StatusBadgeTone> = when (feedback) {
    PerformanceDeckFeedback.TrackAnnounced ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_track_announced) to StatusBadgeTone.POSITIVE

    PerformanceDeckFeedback.NoTrackToAnnounce ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_no_track) to StatusBadgeTone.WARNING

    is PerformanceDeckFeedback.CueSent -> {
        val cueLabel = feedback.preset?.let { stringResource(it.labelRes()) } ?: feedback.label
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_cue_sent, cueLabel) to StatusBadgeTone.POSITIVE
    }

    is PerformanceDeckFeedback.SupporterThanked -> {
        val supporterDisplayName = feedback.supporterName.takeIf { it.isNotBlank() }
            ?: stringResource(ViewerResourceBridge.stringResByName("performance_deck_resident_fallback", "Resident"))
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_supporter_thanked, supporterDisplayName) to StatusBadgeTone.POSITIVE
    }

    PerformanceDeckFeedback.RlvaPublicChatBlocked ->
        stringResource(FeatureWorldToolsR.string.performance_deck_rlva_chat_blocked) to StatusBadgeTone.WARNING

    PerformanceDeckFeedback.NotConnected ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_not_connected) to StatusBadgeTone.WARNING

    is PerformanceDeckFeedback.ParcelStreamPushed ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_parcel_pushed, feedback.label) to StatusBadgeTone.POSITIVE

    PerformanceDeckFeedback.ParcelNotAuthorized ->
        stringResource(FeatureWorldToolsR.string.performance_deck_parcel_readonly_hint) to StatusBadgeTone.WARNING

    PerformanceDeckFeedback.InvalidStreamUrl ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_invalid_url) to StatusBadgeTone.ERROR

    PerformanceDeckFeedback.ParcelPushFailed ->
        stringResource(FeatureWorldToolsR.string.performance_deck_feedback_parcel_push_failed) to StatusBadgeTone.ERROR
}

private fun BuiltInHostCuePreset.labelRes(): Int = when (this) {
    BuiltInHostCuePreset.WELCOME -> ViewerResourceBridge.stringResByName("performance_deck_cue_welcome_label", "Welcome to the club!")
    BuiltInHostCuePreset.REQUESTS -> ViewerResourceBridge.stringResByName("performance_deck_cue_requests_label", "Requests open in IM")
    BuiltInHostCuePreset.TIP_JAR -> ViewerResourceBridge.stringResByName("performance_deck_cue_tipjar_label", "Tip jar on stage")
    BuiltInHostCuePreset.NEXT_DJ -> ViewerResourceBridge.stringResByName("performance_deck_cue_next_dj_label", "Next DJ in 10 mins")
}

private fun BuiltInHostCuePreset.messageRes(): Int = when (this) {
    BuiltInHostCuePreset.WELCOME -> ViewerResourceBridge.stringResByName("performance_deck_cue_welcome_message", "Welcome to the club! Grab a spot on the dance floor and enjoy the set!")
    BuiltInHostCuePreset.REQUESTS -> ViewerResourceBridge.stringResByName("performance_deck_cue_requests_message", "Song requests and dedications are open — send me an IM anytime!")
    BuiltInHostCuePreset.TIP_JAR -> ViewerResourceBridge.stringResByName("performance_deck_cue_tipjar_message", "Enjoying the music? The tip jar is on stage — every L\$ is appreciated!")
    BuiltInHostCuePreset.NEXT_DJ -> ViewerResourceBridge.stringResByName("performance_deck_cue_next_dj_message", "Stick around! Our next DJ takes the booth in 10 minutes!")
}

fun formatElapsedDuration(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hours = clamped / 3600L
    val minutes = (clamped % 3600L) / 60L
    val seconds = clamped % 60L
    val h = hours.toString().padStart(2, '0')
    val m = minutes.toString().padStart(2, '0')
    val s = seconds.toString().padStart(2, '0')
    return "$h:$m:$s"
}
