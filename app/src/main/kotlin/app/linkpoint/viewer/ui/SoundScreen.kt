package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.ParcelVideoPolicy
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun resolveSoundTargetSubView(targetKey: String): String? = when (targetKey) {
    SOUND_VOICE_PANEL_KEY, SOUND_LOCAL_3D_PANEL_KEY -> "mixer"
    SOUND_UI_SOUNDS_PANEL_KEY -> "ui_sounds"
    SOUND_NOTIFICATIONS_PANEL_KEY -> "alerts"
    else -> null
}

internal fun resolveSoundTargetIndex(targetKey: String): Int = when (targetKey) {
    SOUND_VOICE_PANEL_KEY -> 0
    SOUND_LOCAL_3D_PANEL_KEY -> 3
    SOUND_UI_SOUNDS_PANEL_KEY -> 0
    SOUND_NOTIFICATIONS_PANEL_KEY -> 0
    else -> -1
}

@Composable
private fun ParcelMediaFilterAccordionSection(
    mediaFilterEnabled: Boolean,
    allowedCount: Int,
    blockedCount: Int,
    onToggleMediaFilter: (Boolean) -> Unit,
    onManageMediaSites: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ThemedAccordionSection(
        title = stringResource(R.string.world_media_filter_enable_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        hasActiveOverride = mediaFilterEnabled || allowedCount > 0 || blockedCount > 0,
        modifier = Modifier.testTag("sound_media_filter_accordion"),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.world_media_filter_enable_title),
            summary = stringResource(R.string.world_media_filter_enable_summary),
            checked = mediaFilterEnabled,
            onCheckedChange = onToggleMediaFilter,
            modifier = Modifier.testTag("sound_media_filter_switch"),
        )
        ThemedButton(
            onClick = onManageMediaSites,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("sound_manage_media_sites_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.PermissionsShield,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(R.string.world_media_filter_manage_button))
        }
        Text(
            text = stringResource(
                R.string.world_media_filter_counts_summary,
                allowedCount,
                blockedCount,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .testTag("sound_media_filter_counts"),
        )
    }
}

/**
 * Full Second Life-grade Audio, Streaming, Media & Local Sounds mixer styled natively for all
 * 6 Linkpoint Layout Packs via [ThemedToolPanel].
 */
@Composable
fun SoundScreen(host: ViewerHost) {
    val cfg by host.audioSettings.collectAsStateWithLifecycle()
    val playing by host.soundController.playing.collectAsStateWithLifecycle()
    val activeSources by host.soundController.activeSources.collectAsStateWithLifecycle()
    val sourceOverrides by host.soundController.sourceOverrides.collectAsStateWithLifecycle()
    val soundHistory by host.soundController.soundHistory.collectAsStateWithLifecycle()
    val logPaused by host.soundController.logPaused.collectAsStateWithLifecycle()
    val previewingSoundId by host.inventorySoundPreview.playingSoundId.collectAsStateWithLifecycle()
    val blacklistSnapshot by host.assetBlacklist.collectAsStateWithLifecycle()
    val mediaFilterSnapshot by host.mediaDomainFilter.collectAsStateWithLifecycle()
    val spatialStatus by host.soundController.spatializerStatus.collectAsStateWithLifecycle()
    val audio by host.parcelAudio.state.collectAsStateWithLifecycle()
    val parcelVideoState by host.parcelVideo.state.collectAsStateWithLifecycle()
    val bookmarks by host.parcelAudio.bookmarks.collectAsStateWithLifecycle()
    val recentTracks by host.parcelAudio.trackJournal.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val playback by host.session.mediaPlayback.collectAsStateWithLifecycle()
    val notificationToneUris by host.notificationToneUris.collectAsStateWithLifecycle()
    val castState by host.castCoordinator.routeState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val performUiAudio = rememberUiAudioPerformer()
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current

    ScopedSoundScreenAudioEffects(host = host)

    LaunchedEffect(Unit) {
        host.castCoordinator.initializeIfAvailable()
    }

    var customUrlDraft by remember(audio.customMusicUrl) { mutableStateOf(audio.customMusicUrl) }
    var videoPlayerUrl by remember { mutableStateOf<String?>(null) }
    var pendingCastVideo by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var pendingClearBucket by remember { mutableStateOf<CacheBucket?>(null) }
    var pendingBookmarkAdd by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingBookmarkRename by remember { mutableStateOf<StreamBookmark?>(null) }
    var pendingBookmarkDelete by remember { mutableStateOf<StreamBookmark?>(null) }
    var pendingClearTracks by remember { mutableStateOf(false) }
    var showManageMediaSites by remember { mutableStateOf(false) }
    var parcelMediaExternalOpenError by remember(audio.media?.url) { mutableStateOf<String?>(null) }

    val openCastPicker = rememberCastRoutePickerLauncher(
        isConnected = castState.isConnected,
        onEnsureInitialized = { host.castCoordinator.initializeIfAvailable() },
    )

    LaunchedEffect(castState.isConnected, pendingCastVideo) {
        val pending = pendingCastVideo ?: return@LaunchedEffect
        if (!castState.isConnected) return@LaunchedEffect
        pendingCastVideo = null
        val _ = host.castCoordinator.castMedia(
            rawUrl = pending.first,
            source = CastMediaSource.PARCEL_VIDEO,
            title = pending.second,
            isVideo = true,
            domainFilterEvaluator = { candidate ->
                host.evaluateMediaDomain(candidate, MediaFilterSource.PARCEL_MEDIA)
            },
        )
    }

    val soundListState = rememberLazyListState()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SOUND] ?: "mixer"
    var parcelMusicExpanded by rememberSaveable { mutableStateOf(castState.isConnected) }
    var local3dExpanded by rememberSaveable { mutableStateOf(false) }
    var parcelMediaExpanded by rememberSaveable { mutableStateOf(false) }
    var diskCachesExpanded by rememberSaveable { mutableStateOf(false) }
    var pendingMixerScrollIndex by remember { mutableStateOf<Int?>(null) }
    val pendingSoundTargetKey by host.openSoundTargetKey.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSoundTargetKey) {
        val targetKey = pendingSoundTargetKey ?: return@LaunchedEffect
        val targetSubView = resolveSoundTargetSubView(targetKey)
        if (targetSubView != null) {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, targetSubView)
            if (targetSubView == "mixer") {
                if (targetKey == SOUND_LOCAL_3D_PANEL_KEY) {
                    local3dExpanded = true
                }
                val targetIndex = resolveSoundTargetIndex(targetKey)
                if (targetIndex >= 0) {
                    pendingMixerScrollIndex = targetIndex
                }
            }
        }
        host.openSoundTargetKey.value = null
    }
    LaunchedEffect(activeSubView, pendingMixerScrollIndex) {
        val targetIndex = pendingMixerScrollIndex ?: return@LaunchedEffect
        if (activeSubView == "mixer") {
            soundListState.animateScrollToItem(targetIndex)
            pendingMixerScrollIndex = null
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        when (activeSubView) {
            "ui_sounds" -> SoundUiSoundsTabContent(
                host = host,
                cfg = cfg,
                notificationToneUris = notificationToneUris,
            )

            "alerts" -> SoundAlertsTabContent(host = host)

            else -> ResponsiveLazyColumn(
                modifier = Modifier.fillMaxSize(),
                listModifier = Modifier.testTag("sound_mixer_list"),
                maxWidth = 760.dp,
                state = soundListState,
                applyShellOverlayBottomPadding = true,
            ) {
                item(key = SOUND_VOICE_PANEL_KEY) {
                    VoiceControlsSheet(host = host)
                }

                item(key = "master_mixer") {
                    ThemedToolPanel(
                        title = stringResource(R.string.world_sound_world_audio_master),
                        subtitle =
                        if (cfg.masterMuted) {
                            stringResource(R.string.world_sound_world_audio_muted)
                        } else {
                            stringResource(
                                R.string.world_sound_world_master_percent,
                                (cfg.masterVolume * 100).roundToInt(),
                            )
                        },
                        accentColor =
                        if (cfg.masterMuted) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        headerActions = {
                            ThemedIconButton(
                                onClick = {
                                    val nextMuted = !cfg.masterMuted
                                    host.setAudio { it.copy(masterMuted = nextMuted) }
                                    LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                                },
                                modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("sound_master_mute"),
                                playInteractionSound = false,
                            ) {
                                Icon(
                                    imageVector =
                                    if (cfg.masterMuted) {
                                        LinkpointIcons.Media.VolumeMuted
                                    } else {
                                        LinkpointIcons.Media.VolumeOn
                                    },
                                    contentDescription =
                                    if (cfg.masterMuted) {
                                        stringResource(R.string.world_sound_unmute_world_audio)
                                    } else {
                                        stringResource(R.string.world_sound_mute_world_audio)
                                    },
                                )
                            }
                        },
                    ) {
                        ThemedLabeledSlider(
                            label = stringResource(R.string.world_sound_world_master_volume),
                            value = cfg.masterVolume,
                            onValueChange = { v -> host.setAudio { it.copy(masterVolume = v, masterMuted = false) } },
                            enabled = !cfg.masterMuted,
                            unit = SliderValueUnit.PERCENT,
                            sliderModifier = Modifier.testTag("sound_master_slider"),
                        )
                        Text(
                            text = stringResource(R.string.world_sound_world_master_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_audio_voice_mute_when_minimized_title),
                            summary = stringResource(R.string.settings_audio_voice_mute_when_minimized_summary),
                            checked = cfg.muteWhenMinimized,
                            onCheckedChange = { muted -> host.setAudio { it.copy(muteWhenMinimized = muted) } },
                            modifier = Modifier.testTag("sound_master_mute_when_minimized"),
                        )
                    }
                }

                item(key = "parcel_music_stream") {
                    ParcelMusicStreamPanel(
                        host = host,
                        cfg = cfg,
                        audio = audio,
                        castState = castState,
                        onOpenCastPicker = openCastPicker,
                        parcelMusic = parcel?.musicUrl?.takeIf { it.isNotBlank() },
                        parcelName = parcel?.name?.takeIf { it.isNotBlank() },
                        customUrlDraft = customUrlDraft,
                        onCustomUrlDraftChange = { customUrlDraft = it },
                        bookmarks = bookmarks,
                        recentTracks = recentTracks,
                        ctx = ctx,
                        onRequestBookmarkAdd = { suggested, url -> pendingBookmarkAdd = suggested to url },
                        onRequestBookmarkRename = { bookmark -> pendingBookmarkRename = bookmark },
                        onRequestClearTracks = { pendingClearTracks = true },
                        onRequestBookmarkDelete = { bookmark -> pendingBookmarkDelete = bookmark },
                        collapsible = true,
                        expanded = parcelMusicExpanded,
                        onToggleExpanded = { parcelMusicExpanded = !parcelMusicExpanded },
                        collapseToggleTestTag = "sound_panel_toggle_parcel_music",
                    )
                }

                item(key = "local_3d_sounds") {
                    ThemedToolPanel(
                        title = stringResource(R.string.world_sound_local_3d_panel_title),
                        subtitle = if (cfg.effectiveSoundOn) {
                            pluralStringResource(R.plurals.world_sound_local_3d_panel_subtitle_active, playing, playing)
                        } else {
                            stringResource(R.string.settings_cellular_data_saver_mode_off)
                        },
                        collapsible = true,
                        expanded = local3dExpanded,
                        onToggleExpanded = { local3dExpanded = !local3dExpanded },
                        collapseToggleTestTag = "sound_panel_toggle_local_3d",
                    ) {
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_sound_3d_ambient),
                            summary = stringResource(R.string.world_sound_3d_ambient_summary),
                            checked = cfg.soundOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(soundOn = on) } },
                            modifier = Modifier.testTag("sound_3d_switch"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(R.string.world_sound_3d_volume_label),
                            value = cfg.soundVolume,
                            onValueChange = { v -> host.setAudio { it.copy(soundVolume = v) } },
                            enabled = cfg.effectiveSoundOn,
                            unit = SliderValueUnit.PERCENT,
                            sliderModifier = Modifier.testTag("sound_3d_slider"),
                        )
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_sound_spatialize_camera),
                            summary = if (cfg.earsAtCamera) {
                                stringResource(R.string.world_sound_ears_camera_summary)
                            } else {
                                stringResource(R.string.world_sound_ears_avatar_summary)
                            },
                            checked = cfg.earsAtCamera,
                            onCheckedChange = { on -> host.setAudio { it.copy(earsAtCamera = on) } },
                            modifier = Modifier.testTag("sound_ears_camera_switch"),
                        )
                        SpatialAndRadarControlsSection(
                            cfg = cfg,
                            spatialStatus = spatialStatus,
                            host = host,
                        )
                        ThemedHorizontalDivider()
                        LiveSpatialMixerSection(
                            activeSources = activeSources,
                            overrides = sourceOverrides,
                            onSetSourceGain = { sourceKey, gain ->
                                host.soundController.setSourceGain(sourceKey, gain)
                            },
                            onToggleSessionMute = { sourceKey ->
                                val nextMuted = host.soundController.toggleSessionMute(sourceKey)
                                LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                            },
                            onResetAllOverrides = {
                                val previousOverrides = host.soundController.sourceOverrides.value
                                host.soundController.resetSourceOverrides()
                                if (snackbarHost != null && previousOverrides.hasOverrides) {
                                    val msg = ctx.getString(R.string.world_sound_live_mixer_reset_all_undo)
                                    val undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action)
                                    scope.launch {
                                        val _ = showUndoSnackbar(
                                            hostState = snackbarHost,
                                            message = msg,
                                            undoLabel = undoLabel,
                                        ) {
                                            host.soundController.restoreSourceOverrides(previousOverrides)
                                        }
                                    }
                                }
                            },
                        )
                        ThemedHorizontalDivider()
                        SoundExplorerSection(
                            entries = soundHistory,
                            activeChannelCount = playing,
                            logPaused = logPaused,
                            previewingSoundId = previewingSoundId,
                            blacklistedSoundIds = blacklistSnapshot.soundIds,
                            permanentBlacklistedSoundIds = blacklistSnapshot.permanentIds,
                            selfAvatarId = host.session.selfId,
                            onTogglePauseLog = { paused -> host.soundController.setLogPaused(paused) },
                            onStopAllSounds = { host.soundController.stopAllSounds() },
                            onPlayLocally = { soundId ->
                                host.sounds.request(soundId)
                                val _ = host.inventorySoundPreview.play(soundId)
                            },
                            onStopLocally = { host.inventorySoundPreview.stop() },
                            onLookAt = { entry ->
                                host.focusCameraTarget.value = CameraFocusTarget(
                                    fallbackPosition = entry.worldPosition,
                                    localId = entry.objectId?.let { host.session.scene.findByFullId(it)?.localId },
                                    fullId = entry.objectId,
                                    displayName = entry.label,
                                )
                            },
                            onStopSound = { soundId -> host.soundController.stopSound(soundId) },
                            onBlacklistTemporary = { entry ->
                                val _ = host.derenderTemporary(
                                    id = entry.soundId,
                                    name = entry.label,
                                    type = AssetBlacklistType.SOUND,
                                )
                            },
                            onBlacklistPermanent = { entry ->
                                val _ = host.derenderPermanent(
                                    id = entry.soundId,
                                    name = entry.label,
                                    type = AssetBlacklistType.SOUND,
                                )
                            },
                            onMuteSource = { entry ->
                                val muteTarget = entry.objectId ?: entry.ownerId
                                if (muteTarget != null) {
                                    host.session.muteEntity(
                                        id = muteTarget,
                                        name = entry.label,
                                        isObject = entry.sourceCategory == SoundSourceCategory.OBJECT && entry.objectId != null,
                                    )
                                }
                            },
                            onCopySoundUuid = { soundId ->
                                val cm = ctx.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        LocalizedContextProvider.wrap(ctx)
                                            .getString(R.string.world_sound_uuid_clip_label),
                                        soundId.toString(),
                                    ),
                                )
                            },
                        )
                    }
                }

                item(key = "parcel_media") {
                    val media = audio.media
                    ThemedToolPanel(
                        title = stringResource(R.string.world_sound_parcel_media_panel_title),
                        subtitle =
                        if (media ==
                            null
                        ) {
                            stringResource(R.string.world_sound_parcel_media_none_subtitle)
                        } else {
                            statusText(audio.mediaStatus, audio.mediaMessage, cfg.effectiveMediaOn)
                        },
                        collapsible = true,
                        expanded = parcelMediaExpanded,
                        onToggleExpanded = { parcelMediaExpanded = !parcelMediaExpanded },
                        collapseToggleTestTag = "sound_panel_toggle_parcel_media",
                    ) {
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_sound_parcel_media),
                            checked = cfg.mediaOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(mediaOn = on) } },
                            modifier = Modifier.testTag("sound_media_switch"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(R.string.world_sound_parcel_media_volume_label),
                            value = cfg.mediaVolume,
                            onValueChange = { v -> host.setAudio { it.copy(mediaVolume = v) } },
                            enabled = cfg.effectiveMediaOn,
                            unit = SliderValueUnit.PERCENT,
                            sliderModifier = Modifier.testTag("sound_media_slider"),
                        )
                        ThemedHorizontalDivider()
                        ParcelMediaFilterAccordionSection(
                            mediaFilterEnabled = cfg.mediaFilterEnabled,
                            allowedCount = mediaFilterSnapshot.allowedDomains.size,
                            blockedCount = mediaFilterSnapshot.blockedDomains.size,
                            onToggleMediaFilter = { on -> host.setAudio { it.copy(mediaFilterEnabled = on) } },
                            onManageMediaSites = { showManageMediaSites = true },
                        )
                        ThemedHorizontalDivider()
                        if (media == null) {
                            Text(
                                stringResource(R.string.world_sound_this_parcel_has_no_media),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            if (media.description.isNotBlank()) {
                                Text(
                                    media.description,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            Text(
                                media.url.ifBlank {
                                    stringResource(R.string.world_sound_texture_only_no_url)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val kind =
                                when {
                                    media.isAudioOnly -> stringResource(R.string.world_sound_media_kind_audio)
                                    media.type.isNotBlank() -> media.type
                                    else -> stringResource(R.string.world_sound_media_kind_video_or_web)
                                }
                            val size = if (media.width > 0 && media.height > 0) " · ${media.width}×${media.height}" else ""
                            Text(
                                if (media.loop) {
                                    stringResource(R.string.world_sound_media_meta_loops, "$kind$size")
                                } else {
                                    "$kind$size"
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                            ThemedInlineStatusBanner(
                                message =
                                stringResource(
                                    R.string.world_sound_region_command,
                                    when (playback.state) {
                                        MediaState.PLAYING -> stringResource(R.string.world_sound_state_playing)
                                        MediaState.PAUSED -> stringResource(R.string.world_sound_state_paused)
                                        MediaState.STOPPED -> stringResource(R.string.world_sound_state_stopped)
                                    },
                                ) +
                                    if (playback.timeSeconds > 0f) {
                                        stringResource(R.string.world_sound_region_command_at_seconds, playback.timeSeconds)
                                    } else {
                                        ""
                                    },
                                tone = StatusBadgeTone.NEUTRAL,
                                textStyle = MaterialTheme.typography.labelSmall,
                                liveRegionMode = LiveRegionMode.Polite,
                                modifier = Modifier.testTag("sound_region_command_status"),
                            )
                            if (media.isAudioOnly && media.url.isNotBlank()) {
                                val isMediaPlaying = audio.isMediaPlaying
                                ThemedButton(
                                    onClick = { host.parcelAudio.toggleMediaPlayback() },
                                    modifier =
                                    Modifier
                                        .defaultMinSize(
                                            minHeight = 48.dp,
                                        ).testTag("sound_media_toggle_play"),
                                ) {
                                    Icon(
                                        if (isMediaPlaying) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                        contentDescription = null,
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(
                                        if (isMediaPlaying) {
                                            stringResource(R.string.world_sound_stop_media)
                                        } else {
                                            stringResource(R.string.world_sound_play_media)
                                        },
                                    )
                                }
                            } else if (media.url.isNotBlank()) {
                                val isVideo = isLikelyVideoUrl(media.url, media.type)
                                val supportsInWorldVideo = ParcelVideoPolicy.isEligibleInWorldParcelVideo(media)
                                val externalUrl = validatedExternalParcelMediaUrl(media.url)
                                if (isVideo || externalUrl != null) {
                                    ThemedFlowActionRow {
                                        if (supportsInWorldVideo) {
                                            val inWorldPlaying = parcelVideoState.isPlayingOrBuffering
                                            ThemedButton(
                                                onClick = {
                                                    val evaluation =
                                                        host.evaluateMediaDomain(
                                                            url = media.url,
                                                            source = MediaFilterSource.PARCEL_MEDIA,
                                                        )
                                                    if (evaluation == MediaDomainEvaluation.ALLOWED) {
                                                        val _ = host.parcelVideo.togglePlayPause()
                                                    }
                                                },
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(
                                                        minHeight = 48.dp,
                                                    ).testTag("sound_media_play_in_world"),
                                            ) {
                                                Icon(
                                                    if (inWorldPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Video,
                                                    contentDescription = null,
                                                )
                                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                                Text(
                                                    if (inWorldPlaying) {
                                                        stringResource(R.string.world_sound_pause_in_world)
                                                    } else {
                                                        stringResource(R.string.world_sound_play_in_world)
                                                    },
                                                )
                                            }
                                            if (parcelVideoState.isActive) {
                                                ThemedButton(
                                                    onClick = {
                                                        val wasMuted = parcelVideoState.isMuted
                                                        host.parcelVideo.toggleMute()
                                                        LinkpointUiAudio.performToggle(performUiAudio, wasMuted)
                                                    },
                                                    variant = ThemedButtonVariant.OUTLINED,
                                                    playInteractionSound = false,
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(
                                                            minHeight = 48.dp,
                                                        ).testTag("sound_media_mute_in_world"),
                                                ) {
                                                    Icon(
                                                        if (parcelVideoState.isMuted) {
                                                            LinkpointIcons.Media.VolumeMuted
                                                        } else {
                                                            LinkpointIcons.Media.VolumeOn
                                                        },
                                                        contentDescription = null,
                                                    )
                                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                                    Text(
                                                        if (parcelVideoState.isMuted) {
                                                            stringResource(R.string.world_sound_unmute_in_world)
                                                        } else {
                                                            stringResource(R.string.world_sound_mute_in_world)
                                                        },
                                                    )
                                                }
                                                ThemedButton(
                                                    onClick = { host.parcelVideo.stop() },
                                                    variant = ThemedButtonVariant.OUTLINED,
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(
                                                            minHeight = 48.dp,
                                                        ).testTag("sound_media_stop_in_world"),
                                                ) {
                                                    Icon(LinkpointIcons.Media.Stop, contentDescription = null)
                                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                                    Text(stringResource(R.string.world_sound_stop_media))
                                                }
                                            }
                                        }
                                        if (isVideo) {
                                            ThemedButton(
                                                onClick = {
                                                    val evaluation =
                                                        host.evaluateMediaDomain(
                                                            url = media.url,
                                                            source = MediaFilterSource.PARCEL_MEDIA,
                                                        )
                                                    if (evaluation == MediaDomainEvaluation.ALLOWED) {
                                                        host.parcelVideo.pause()
                                                        videoPlayerUrl = media.url
                                                    }
                                                },
                                                variant = if (supportsInWorldVideo) {
                                                    ThemedButtonVariant.OUTLINED
                                                } else {
                                                    ThemedButtonVariant.PRIMARY
                                                },
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(
                                                        minHeight = 48.dp,
                                                    ).testTag("sound_media_play_video"),
                                            ) {
                                                Icon(LinkpointIcons.Media.Play, contentDescription = null)
                                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                                Text(stringResource(R.string.world_sound_watch_in_app))
                                            }
                                        }
                                        if (isVideo && castState.isCastAvailable) {
                                            ThemedButton(
                                                onClick = {
                                                    val evaluation =
                                                        host.evaluateMediaDomain(
                                                            url = media.url,
                                                            source = MediaFilterSource.PARCEL_MEDIA,
                                                        )
                                                    if (evaluation == MediaDomainEvaluation.ALLOWED) {
                                                        val videoTitle = media.description.ifBlank { null }
                                                        if (castState.isConnected) {
                                                            val _ = scope.launch {
                                                                val _ = host.castCoordinator.castMedia(
                                                                    rawUrl = media.url,
                                                                    source = CastMediaSource.PARCEL_VIDEO,
                                                                    title = videoTitle,
                                                                    isVideo = true,
                                                                    domainFilterEvaluator = { candidate ->
                                                                        host.evaluateMediaDomain(
                                                                            candidate,
                                                                            MediaFilterSource.PARCEL_MEDIA,
                                                                        )
                                                                    },
                                                                )
                                                            }
                                                        } else {
                                                            pendingCastVideo = media.url to videoTitle
                                                            openCastPicker()
                                                        }
                                                    }
                                                },
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(
                                                        minHeight = 48.dp,
                                                    ).testTag("sound_media_cast_video"),
                                            ) {
                                                Icon(LinkpointIcons.Media.ParcelStream, contentDescription = null)
                                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                                Text(stringResource(R.string.world_sound_cast_video_button))
                                            }
                                        }
                                        if (externalUrl != null) {
                                            ParcelMediaExternalOpenButton(
                                                host = host,
                                                media = media,
                                                onErrorChange = { parcelMediaExternalOpenError = it },
                                            )
                                        }
                                    }
                                    ParcelMediaExternalOpenErrorBanner(parcelMediaExternalOpenError)
                                }
                            }
                            if (castState.isConnected && castState.activeSource == CastMediaSource.PARCEL_VIDEO) {
                                ActiveCastRouteStrip(
                                    castState = castState,
                                    onTogglePlayPause = { host.castCoordinator.togglePlayPauseRemote() },
                                    onStop = { host.castCoordinator.stopRemote() },
                                    onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                                    onDisconnect = { host.castCoordinator.disconnect() },
                                    testTagPrefix = "sound_media_cast_strip",
                                )
                            }
                        }
                    }
                }

                item(key = "audio_streaming_cache") {
                    AudioStreamingCachePanel(
                        host = host,
                        onRequestClearBucket = { pendingClearBucket = it },
                        collapsible = true,
                        expanded = diskCachesExpanded,
                        onToggleExpanded = { diskCachesExpanded = !diskCachesExpanded },
                        collapseToggleTestTag = "sound_panel_toggle_disk_caches",
                    )
                }
            }
        }
    }

    pendingClearBucket?.let { bucket ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_cache_confirm_clear_bucket_title, stringResource(bucket.labelRes())),
            message = stringResource(R.string.settings_cache_confirm_clear_bucket_message, stringResource(bucket.labelRes())),
            confirmLabel = stringResource(R.string.settings_cache_settings_clear),
            onConfirm = {
                pendingClearBucket = null
                host.clearCacheBucket(bucket)
            },
            onDismiss = { pendingClearBucket = null },
            confirmTestTag = "sound_clear_cache_confirm",
        )
    }

    videoPlayerUrl?.let { url ->
        ParcelVideoPlayerDialog(host = host, url = url, volume = cfg.effectiveMediaVolume, onDismiss = {
            videoPlayerUrl =
                null
        })
    }

    if (showManageMediaSites) {
        ManageMediaSitesDialog(
            snapshot = mediaFilterSnapshot,
            onAddAllowed = host::addAllowedMediaDomain,
            onAddBlocked = host::addBlockedMediaDomain,
            onRemoveAllowed = host::removeAllowedMediaDomain,
            onRemoveBlocked = host::removeBlockedMediaDomain,
            onClearSessionDecisions = host::clearMediaFilterSessionDecisions,
            onDismiss = { showManageMediaSites = false },
        )
    }

    SoundStreamLibraryDialogs(
        pendingBookmarkAdd = pendingBookmarkAdd,
        pendingBookmarkRename = pendingBookmarkRename,
        pendingClearTracks = pendingClearTracks,
        onConfirmAdd = { label, url ->
            val _ = host.parcelAudio.addBookmark(label = label, url = url)
            pendingBookmarkAdd = null
        },
        onDismissAdd = { pendingBookmarkAdd = null },
        onConfirmRename = { bookmark, newLabel ->
            val _ = host.parcelAudio.renameBookmark(bookmark.id, newLabel)
            pendingBookmarkRename = null
        },
        onDismissRename = { pendingBookmarkRename = null },
        onConfirmClearTracks = {
            host.parcelAudio.clearTrackJournal()
            pendingClearTracks = false
        },
        onDismissClearTracks = { pendingClearTracks = false },
        pendingBookmarkDelete = pendingBookmarkDelete,
        onConfirmDeleteBookmark = { bookmark ->
            val _ = host.parcelAudio.removeBookmark(bookmark.id)
            pendingBookmarkDelete = null
        },
        onDismissDeleteBookmark = { pendingBookmarkDelete = null },
    )
}

@Composable
private fun ParcelMediaExternalOpenButton(
    host: ViewerHost,
    media: app.linkpoint.core.model.ParcelMedia,
    onErrorChange: (String?) -> Unit,
) {
    val ctx = LocalContext.current
    val browserUnavailableMsg = stringResource(R.string.world_sound_external_browser_unavailable)
    ThemedButton(
        onClick = {
            val safeUrl = validatedExternalParcelMediaUrl(media.url)
            if (safeUrl != null) {
                val evaluation = host.evaluateMediaDomain(
                    url = safeUrl,
                    source = MediaFilterSource.PARCEL_MEDIA,
                )
                if (evaluation == MediaDomainEvaluation.ALLOWED) {
                    val launchResult = ctx.launchExternalIntentSafely(
                        Intent(
                            Intent.ACTION_VIEW,
                            safeUrl.toUri(),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    onErrorChange(if (launchResult.isFailure) browserUnavailableMsg else null)
                }
            }
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("sound_media_open_externally"),
        variant = ThemedButtonVariant.OUTLINED,
    ) {
        Text(stringResource(R.string.world_sound_open_externally))
    }
}

@Composable
private fun ParcelMediaExternalOpenErrorBanner(errorMessage: String?) {
    if (errorMessage != null) {
        ThemedInlineStatusBanner(
            message = errorMessage,
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("sound_media_external_open_error"),
        )
    }
}
