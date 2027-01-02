package app.linkpoint.viewer.ui

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BedtimeWindDownSheet
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SleepTimerChip
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.time.ZoneId
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelMusicStreamPanel(
    host: ViewerHost,
    cfg: AudioSettings,
    audio: ParcelAudioState,
    castState: CastRouteState,
    onOpenCastPicker: () -> Unit,
    parcelMusic: String?,
    parcelName: String?,
    customUrlDraft: String,
    onCustomUrlDraftChange: (String) -> Unit,
    bookmarks: List<StreamBookmark>,
    recentTracks: List<TrackJournalEntry>,
    ctx: Context,
    onRequestBookmarkAdd: (String, String) -> Unit,
    onRequestBookmarkRename: (StreamBookmark) -> Unit,
    onRequestClearTracks: () -> Unit,
    onRequestBookmarkDelete: (StreamBookmark) -> Unit = { bookmark ->
        val _ = host.parcelAudio.removeBookmark(bookmark.id)
    },
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val activeUrl = audio.activeMusicUrl
    val meta = audio.musicMeta
    val musicStatusLabel = statusText(audio.music, audio.musicMessage, cfg.effectiveMusicOn)
    val sleepTimerState by host.sleepTimer.state.collectAsStateWithLifecycle()
    var sleepTimerSheetOpen by rememberSaveable { mutableStateOf(false) }
    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_sound_parcel_music_title),
        subtitle = buildString {
            append(musicStatusLabel)
            meta.bitrateKbps?.let { append(" · $it kbps") }
        },
        accentColor = MaterialTheme.colorScheme.secondary,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        headerActions = {
            CastRouteButton(
                castState = castState,
                onClick = onOpenCastPicker,
                testTag = "sound_music_cast_button",
            )
        },
    ) {
        if (castState.isConnected &&
            (
                castState.activeSource == CastMediaSource.NONE ||
                    castState.activeSource == CastMediaSource.PARCEL_MUSIC ||
                    castState.activeSource == CastMediaSource.PARCEL_MEDIA_AUDIO
                )
        ) {
            ParcelAudioCastRouteStrip(
                castState = castState,
                onPlay = host.parcelAudio::playFromMediaControls,
                onPause = host.parcelAudio::pauseFromMediaControls,
                onStop = host.parcelAudio::stopFromMediaControls,
                onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                onDisconnect = { host.castCoordinator.disconnect() },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_sound_music_stream_title),
                summary = stringResource(FeatureWorldToolsR.string.settings_sound_music_stream_summary),
                checked = cfg.musicOn,
                onCheckedChange = { on -> host.setAudio { it.copy(musicOn = on) } },
                modifier =
                Modifier
                    .weight(1f)
                    .testTag("sound_music_switch"),
            )
            if (activeUrl != null) {
                ThemedIconButton(
                    onClick = { host.parcelAudio.reconnectMusic() },
                    modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("sound_music_reconnect"),
                ) {
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(FeatureWorldToolsR.string.settings_sound_reconnect_stream_cd))
                }
            }
        }
        if (audio.meteredPaused) {
            ThemedInlineStatusBanner(
                message = stringResource(ViewerResourceBridge.stringResByName("sound_metered_audio_paused_notice", "Parcel audio is paused by Cellular Data Saver to protect your mobile data plan.")),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("sound_metered_paused_banner"),
                bottomAction = {
                    ThemedButton(
                        onClick = { host.parcelAudio.allowPlaybackOnMeteredNetwork() },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sound_metered_play_anyway"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.sound_metered_audio_play_anyway))
                    }
                },
            )
        }
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_sound_music_volume_label),
            value = cfg.musicVolume,
            onValueChange = { v -> host.setAudio { it.copy(musicVolume = v) } },
            enabled = cfg.effectiveMusicOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("sound_music_slider"),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sound_music_sleep_timer_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.bedtime_wind_down_panel_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val actionSummary = when (
                    if (sleepTimerState.isActive) sleepTimerState.postFadeAction else cfg.sleepTimerPostFadeAction
                ) {
                    SleepTimerPostFadeAction.PAUSE_STREAM -> stringResource(ViewerResourceBridge.stringResByName("bedtime_wind_down_action_pause", "Pause stream"))
                    SleepTimerPostFadeAction.PAUSE_AND_AWAY -> stringResource(ViewerResourceBridge.stringResByName("bedtime_wind_down_action_away", "Pause + Set Away"))
                    SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT -> stringResource(ViewerResourceBridge.stringResByName("bedtime_wind_down_action_disconnect", "Pause + Disconnect"))
                }
                Text(
                    text = if (sleepTimerState.isActive) {
                        "${sleepTimerState.formattedRemaining} · $actionSummary"
                    } else {
                        stringResource(
                            FeatureWorldToolsR.string.bedtime_wind_down_panel_inactive_summary,
                            cfg.effectiveSleepTimerFadeSeconds,
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sound_music_sleep_timer_summary"),
                )
            }
            SleepTimerChip(
                sleepTimerState = sleepTimerState,
                onClick = { sleepTimerSheetOpen = true },
                compactInactive = false,
                modifier = Modifier.testTag("sound_music_sleep_timer_chip"),
            )
        }
        if (sleepTimerState.isActive) {
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedButton(
                    onClick = { val _ = host.extendSleepTimer() },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_music_sleep_timer_extend_15m"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("bedtime_wind_down_extend_15m", "+15m")))
                }
                ThemedButton(
                    onClick = host::cancelSleepTimer,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_music_sleep_timer_cancel"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("bedtime_wind_down_cancel_timer", "Cancel timer")))
                }
            }
        }
        if (sleepTimerSheetOpen) {
            BedtimeWindDownSheet(
                sleepTimerState = sleepTimerState,
                audioSettings = cfg,
                onStartPreset = { minutes ->
                    host.startSleepTimer(
                        durationMinutes = minutes,
                        fadeSeconds = cfg.effectiveSleepTimerFadeSeconds,
                        postFadeAction = cfg.sleepTimerPostFadeAction,
                    )
                },
                onFadeSecondsChange = host::updateSleepTimerFadeSeconds,
                onPostFadeActionChange = host::updateSleepTimerPostFadeAction,
                onExtend15m = { val _ = host.extendSleepTimer() },
                onCancelTimer = host::cancelSleepTimer,
                onDismiss = { sleepTimerSheetOpen = false },
            )
        }
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_sound_stream_status, musicStatusLabel),
            style = MaterialTheme.typography.labelSmall,
            color =
            if (audio.music == StreamStatus.ERROR) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.linkpointPoliteStatus(),
        )
        if (!meta.nowPlaying.isNullOrBlank() || !meta.station.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    LinkpointIcons.Media.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                    meta.nowPlaying?.let {
                        Text(
                            it,
                            style =
                            MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    meta.station?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        ActiveTrackQuickActions(
            nowPlaying = meta.nowPlaying,
            station = meta.station,
            activeUrl = activeUrl,
            onCopy = { title -> copyTrackTitle(ctx, title) },
            onShare = { title, station -> shareTrackTitle(ctx, title, station) },
            onSearch = { title -> searchTrackTitle(ctx, title) },
            onBookmarkStream = { url ->
                val suggested = meta.station?.takeIf { it.isNotBlank() }
                    ?: parcelName?.takeIf { it.isNotBlank() }
                    ?: ""
                onRequestBookmarkAdd(suggested, url)
            },
            onOpenPerformanceDeck = {
                host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "PERFORMANCE_DECK",
                    pushMoreScreen = true,
                )
            },
        )
        Text(
            text =
            when {
                audio.customMusicUrl.isNotBlank() -> {
                    stringResource(FeatureWorldToolsR.string.world_sound_custom_override_url, audio.customMusicUrl)
                }

                parcelMusic != null -> {
                    stringResource(FeatureWorldToolsR.string.world_sound_parcel_stream_url, parcelMusic)
                }

                else -> {
                    stringResource(FeatureWorldToolsR.string.world_sound_no_music_stream_hint)
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedHorizontalDivider()
        var customStreamExpanded by rememberSaveable {
            mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.PARCEL_MUSIC_CUSTOM_STREAM))
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_sound_custom_stream_url_override_optional),
            expanded = customStreamExpanded,
            onToggle = { customStreamExpanded = !customStreamExpanded },
            hasActiveOverride = audio.customMusicUrl.isNotBlank(),
            activeBadgeTestTag = "sound_custom_stream_accordion_override_badge",
            modifier = Modifier.testTag("sound_custom_stream_accordion"),
        ) {
            val isInvalidUrl =
                customUrlDraft.isNotBlank() && !StreamUrlResolver.isPlayableHttpUrl(customUrlDraft)
            val customStreamError =
                if (isInvalidUrl) {
                    stringResource(FeatureWorldToolsR.string.world_sound_enter_an_http_or_https)
                } else {
                    null
                }
            ThemedTextField(
                value = customUrlDraft,
                onValueChange = onCustomUrlDraftChange,
                label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_custom_stream_url_override_optional)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_sound_https_stream_example_com_listen)) },
                singleLine = true,
                isError = isInvalidUrl,
                errorMessage = customStreamError,
                supportingText = {
                    if (customStreamError != null) {
                        Text(
                            text = customStreamError,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("sound_custom_stream_input"),
            )
            ThemedFlowActionRow {
                ThemedButton(
                    enabled =
                    customUrlDraft.isNotBlank() &&
                        StreamUrlResolver.isPlayableHttpUrl(customUrlDraft),
                    onClick = { host.parcelAudio.setCustomMusicUrl(customUrlDraft) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_custom_stream_play"),
                ) {
                    Icon(LinkpointIcons.Media.Play, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_sound_play_stream))
                }
                ThemedButton(
                    enabled =
                    customUrlDraft.isNotBlank() &&
                        StreamUrlResolver.isPlayableHttpUrl(customUrlDraft),
                    onClick = { onRequestBookmarkAdd("", customUrlDraft.trim()) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_custom_stream_bookmark"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.World.Bookmark, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_sound_save_bookmark))
                }
                if (audio.customMusicUrl.isNotBlank()) {
                    ThemedButton(
                        onClick = {
                            onCustomUrlDraftChange("")
                            host.parcelAudio.setCustomMusicUrl("")
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sound_custom_stream_clear"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.world_sound_use_parcel_stream))
                    }
                }
            }
        }
        ThemedHorizontalDivider()
        StreamBookmarksSection(
            bookmarks = bookmarks,
            onPlay = { bookmark -> val _ = host.parcelAudio.playBookmark(bookmark.id) },
            onRename = onRequestBookmarkRename,
            onDelete = onRequestBookmarkDelete,
        )
        ThemedHorizontalDivider()
        RecentTracksSection(
            tracks = recentTracks,
            onCopy = { entry -> copyTrackTitle(ctx, entry.title) },
            onShare = { entry -> shareTrackTitle(ctx, entry.title, entry.station) },
            onSearch = { entry -> searchTrackTitle(ctx, entry.title) },
            onRequestClear = onRequestClearTracks,
        )
    }
}

private fun copyTrackTitle(ctx: Context, title: String) {
    val clean = title.trim()
    if (clean.isEmpty()) return
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm?.setPrimaryClip(
        ClipData.newPlainText(
            LocalizedContextProvider.wrap(ctx).getString(FeatureWorldToolsR.string.world_sound_track_copy),
            clean,
        ),
    )
}

private fun shareTrackTitle(ctx: Context, title: String, station: String?) {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return
    val cleanStation = station?.trim()?.takeIf { it.isNotEmpty() }
    val shareText = if (cleanStation != null) "$cleanTitle · $cleanStation" else cleanTitle
    val chooserTitle = LocalizedContextProvider.wrap(ctx).getString(FeatureWorldToolsR.string.world_sound_track_share_chooser)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, shareText)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        ctx.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        // No share handler installed on this device.
    } catch (_: SecurityException) {
        // Ignore restricted activity launch failures.
    }
}

private fun searchTrackTitle(ctx: Context, title: String) {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return
    val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
        putExtra(SearchManager.QUERY, cleanTitle)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        ctx.startActivity(searchIntent)
        return
    } catch (_: ActivityNotFoundException) {
        // Fall back to a browser search intent below.
    } catch (_: SecurityException) {
        // Fall back to a browser search intent below.
    }
    val fallbackIntent = Intent(
        Intent.ACTION_VIEW,
        "https://www.google.com/search?q=${Uri.encode(cleanTitle)}".toUri(),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        ctx.startActivity(fallbackIntent)
    } catch (_: ActivityNotFoundException) {
        // No browser installed on this device.
    } catch (_: SecurityException) {
        // Ignore restricted activity launch failures.
    }
}

@Composable
private fun ActiveTrackQuickActions(
    nowPlaying: String?,
    station: String?,
    activeUrl: String?,
    onCopy: (String) -> Unit,
    onShare: (String, String?) -> Unit,
    onSearch: (String) -> Unit,
    onBookmarkStream: (String) -> Unit,
    onOpenPerformanceDeck: () -> Unit,
) {
    val cleanTrack = nowPlaying?.trim()?.takeIf { it.isNotEmpty() }
    val playableUrl = activeUrl?.trim()?.takeIf { StreamUrlResolver.isPlayableHttpUrl(it) }

    ThemedFlowActionRow {
        if (cleanTrack != null) {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_sound_track_copy),
                icon = LinkpointIcons.Action.Copy,
                onClick = { onCopy(cleanTrack) },
                modifier = Modifier.testTag("sound_track_copy"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_sound_track_share),
                icon = LinkpointIcons.Action.Share,
                onClick = { onShare(cleanTrack, station) },
                modifier = Modifier.testTag("sound_track_share"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_sound_track_search),
                icon = LinkpointIcons.Action.Search,
                onClick = { onSearch(cleanTrack) },
                modifier = Modifier.testTag("sound_track_search"),
            )
        }
        if (playableUrl != null) {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_stream),
                icon = LinkpointIcons.World.Bookmark,
                onClick = { onBookmarkStream(playableUrl) },
                modifier = Modifier.testTag("sound_track_bookmark_stream"),
            )
        }
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_sound_open_performance_deck),
            icon = LinkpointIcons.Media.AudioStream,
            onClick = onOpenPerformanceDeck,
            modifier = Modifier.testTag("sound_open_performance_deck"),
        )
    }
}

@Composable
private fun StreamBookmarksSection(
    bookmarks: List<StreamBookmark>,
    onPlay: (StreamBookmark) -> Unit,
    onRename: (StreamBookmark) -> Unit,
    onDelete: (StreamBookmark) -> Unit,
) {
    var expanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.PARCEL_MUSIC_BOOKMARKS))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_sound_bookmarks_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = bookmarks.size,
        modifier = Modifier.testTag("sound_bookmarks_accordion"),
        containerModifier = Modifier.testTag("sound_bookmarks_section"),
    ) {
        if (bookmarks.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_sound_bookmarks_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            bookmarks.forEach { bookmark ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sound_bookmark_row_${bookmark.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = bookmark.label,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = bookmark.url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedIconButton(
                        onClick = { onPlay(bookmark) },
                        modifier = Modifier
                            .defaultMinSize(48.dp, 48.dp)
                            .testTag("sound_bookmark_play_${bookmark.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.Play,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_play_cd, bookmark.label),
                        )
                    }
                    var menuExpanded by remember(bookmark.id) { mutableStateOf(false) }
                    Box {
                        ThemedIconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier
                                .defaultMinSize(48.dp, 48.dp)
                                .testTag("sound_bookmark_more_${bookmark.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoreVertical,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_more_cd, bookmark.label),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.testTag("sound_bookmark_menu_${bookmark.id}"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_places_action_rename", "Rename"))) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Edit,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRename(bookmark)
                                },
                                modifier = Modifier.testTag("sound_bookmark_rename_${bookmark.id}"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_places_action_delete", "Delete"))) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDelete(bookmark)
                                },
                                modifier = Modifier.testTag("sound_bookmark_delete_${bookmark.id}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentTracksSection(
    tracks: List<TrackJournalEntry>,
    onCopy: (TrackJournalEntry) -> Unit,
    onShare: (TrackJournalEntry) -> Unit,
    onSearch: (TrackJournalEntry) -> Unit,
    onRequestClear: () -> Unit,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    var expanded by rememberSaveable {
        mutableStateOf(isSoundControlsSectionDefaultExpanded(SoundControlsSectionIds.PARCEL_MUSIC_RECENT_TRACKS))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = tracks.size,
        modifier = Modifier.testTag("sound_recent_tracks_accordion"),
        containerModifier = Modifier.testTag("sound_recent_tracks_section"),
    ) {
        if (tracks.isNotEmpty()) {
            ThemedButton(
                onClick = onRequestClear,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_recent_tracks_clear"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_clear))
            }
        }
        if (tracks.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            tracks.take(25).forEach { entry ->
                val metaParts = buildList {
                    entry.station?.takeIf { it.isNotBlank() }?.let { add(it) }
                    val location = listOfNotNull(
                        entry.parcelName?.takeIf { it.isNotBlank() },
                        entry.regionName?.takeIf { it.isNotBlank() },
                    ).distinct().joinToString(" · ")
                    if (location.isNotEmpty()) add(location)
                    val formattedTime = if (entry.recordedAtMs <= 0L) {
                        "—"
                    } else {
                        runCatching {
                            LocaleFormatters.formatLocalizedTime(
                                timestampMs = entry.recordedAtMs,
                                zoneId = ZoneId.systemDefault(),
                                locale = activeLocale,
                            )
                        }.getOrDefault("—")
                    }
                    add(formattedTime)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sound_recent_track_row_${entry.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = metaParts.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedIconButton(
                        onClick = { onCopy(entry) },
                        modifier = Modifier
                            .defaultMinSize(48.dp, 48.dp)
                            .testTag("sound_recent_track_copy_${entry.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_sound_track_copy_cd, entry.title),
                        )
                    }
                    var menuExpanded by remember(entry.id) { mutableStateOf(false) }
                    Box {
                        ThemedIconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier
                                .defaultMinSize(48.dp, 48.dp)
                                .testTag("sound_recent_track_more_${entry.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoreVertical,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_sound_track_more_cd, entry.title),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.testTag("sound_recent_track_menu_${entry.id}"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(FeatureWorldToolsR.string.world_sound_track_share)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Share,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onShare(entry)
                                },
                                modifier = Modifier.testTag("sound_recent_track_share_${entry.id}"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(FeatureWorldToolsR.string.world_sound_track_search)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Search,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSearch(entry)
                                },
                                modifier = Modifier.testTag("sound_recent_track_search_${entry.id}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SoundStreamLibraryDialogs(
    pendingBookmarkAdd: Pair<String, String>?,
    pendingBookmarkRename: StreamBookmark?,
    pendingClearTracks: Boolean,
    onConfirmAdd: (String, String) -> Unit,
    onDismissAdd: () -> Unit,
    onConfirmRename: (StreamBookmark, String) -> Unit,
    onDismissRename: () -> Unit,
    onConfirmClearTracks: () -> Unit,
    onDismissClearTracks: () -> Unit,
    pendingBookmarkDelete: StreamBookmark? = null,
    onConfirmDeleteBookmark: (StreamBookmark) -> Unit = {},
    onDismissDeleteBookmark: () -> Unit = {},
) {
    pendingBookmarkAdd?.let { (suggestedLabel, url) ->
        BookmarkEditDialog(
            title = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_dialog_add_title),
            initialLabel = suggestedLabel,
            urlSubtitle = url,
            onConfirm = { label -> onConfirmAdd(label, url) },
            onDismiss = onDismissAdd,
        )
    }

    pendingBookmarkRename?.let { bookmark ->
        BookmarkEditDialog(
            title = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_dialog_rename_title),
            initialLabel = bookmark.label,
            urlSubtitle = bookmark.url,
            onConfirm = { newLabel -> onConfirmRename(bookmark, newLabel) },
            onDismiss = onDismissRename,
        )
    }

    if (pendingClearTracks) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_clear_title),
            message = stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_clear_message),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_sound_recent_tracks_clear),
            onConfirm = onConfirmClearTracks,
            onDismiss = onDismissClearTracks,
            confirmTestTag = "sound_recent_tracks_clear_confirm",
        )
    }

    pendingBookmarkDelete?.let { bookmark ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_confirm_delete_title),
            message = stringResource(FeatureWorldToolsR.string.world_sound_bookmark_confirm_delete_message, bookmark.label),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_places_action_delete", "Delete")),
            onConfirm = { onConfirmDeleteBookmark(bookmark) },
            onDismiss = onDismissDeleteBookmark,
            confirmTestTag = "sound_bookmark_delete_confirm",
            dismissTestTag = "sound_bookmark_delete_dismiss",
        )
    }
}

@Composable
private fun BookmarkEditDialog(
    title: String,
    initialLabel: String,
    urlSubtitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var labelDraft by remember(initialLabel, urlSubtitle) { mutableStateOf(initialLabel) }
    ThemedDialog(
        title = title,
        subtitle = urlSubtitle,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sound_bookmark_edit_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(labelDraft) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_bookmark_dialog_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_sound_bookmark_save_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_bookmark_dialog_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        ThemedTextField(
            value = labelDraft,
            onValueChange = { labelDraft = it },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_sound_bookmark_label_field)) },
            placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_sound_bookmark_label_placeholder)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sound_bookmark_label_input"),
        )
    }
}
