package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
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
import app.linkpoint.viewer.audio.UiSoundCategory
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.ParcelVideoPolicy
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveUiAudioProfile
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun resolveSoundTargetIndex(targetKey: String): Int = when (targetKey) {
    SOUND_VOICE_PANEL_KEY -> 0
    SOUND_LOCAL_3D_PANEL_KEY -> 3
    SOUND_UI_SOUNDS_PANEL_KEY -> 4
    SOUND_NOTIFICATIONS_PANEL_KEY -> 5
    else -> -1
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
    val selectedTab = SoundScreenTab.fromSubViewId(subViewSelections[ScreenSubViewRegistry.SCREEN_SOUND])
    var parcelMusicExpanded by rememberSaveable { mutableStateOf(castState.isConnected) }
    var local3dExpanded by rememberSaveable { mutableStateOf(false) }
    var localUiSoundsExpanded by rememberSaveable { mutableStateOf(false) }
    var notificationsExpanded by rememberSaveable { mutableStateOf(false) }
    var spokenReadoutExpanded by rememberSaveable { mutableStateOf(false) }
    var parcelMediaExpanded by rememberSaveable { mutableStateOf(false) }
    var diskCachesExpanded by rememberSaveable { mutableStateOf(false) }
    val pendingSoundTargetKey by host.openSoundTargetKey.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSoundTargetKey) {
        val targetKey = pendingSoundTargetKey ?: return@LaunchedEffect
        val targetIndex = resolveSoundTargetIndex(targetKey)
        if (targetIndex >= 0) {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, SoundScreenTab.MIXER.subViewId)
            when (targetKey) {
                SOUND_NOTIFICATIONS_PANEL_KEY -> notificationsExpanded = true
                SOUND_UI_SOUNDS_PANEL_KEY -> localUiSoundsExpanded = true
                SOUND_LOCAL_3D_PANEL_KEY -> local3dExpanded = true
            }
            soundListState.animateScrollToItem(targetIndex)
        }
        host.openSoundTargetKey.value = null
    }

    val density = LocalLinkpointLook.current.densityTokens
    val hostedInShell = LocalShellHostedSubViewKey.current == ScreenSubViewRegistry.SCREEN_SOUND

    Column(Modifier.fillMaxSize()) {
        if (!hostedInShell) {
            SoundScreenTabStrip(
                selectedTab = selectedTab,
                onSelectTab = { host.subViews.select(ScreenSubViewRegistry.SCREEN_SOUND, it.subViewId) },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when (selectedTab) {
                SoundScreenTab.UI_SOUNDS -> SoundUiSoundsTabContent(
                    host = host,
                    cfg = cfg,
                    notificationToneUris = notificationToneUris,
                )

                SoundScreenTab.ALERTS -> SoundAlertsTabContent(host = host)

                SoundScreenTab.MIXER -> ResponsiveLazyColumn(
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
                                        val undoLabel = ctx.getString(R.string.shell_undo_action)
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

                    item(key = "local_ui_sounds") {
                        val activePack = LocalLinkpointLayout.current
                        val activeProfile = resolveUiAudioProfile(
                            navChrome = activePack.navChrome,
                            packThemeEnabled = cfg.uiPackAudioThemeEnabled,
                        )
                        val packThemeSummary = if (cfg.uiPackAudioThemeEnabled) {
                            stringResource(
                                R.string.sound_ui_pack_theme_summary,
                                stringResource(activeProfile.labelRes),
                                activePack.name,
                            )
                        } else {
                            stringResource(R.string.sound_ui_pack_theme_summary_neutral)
                        }
                        ThemedToolPanel(
                            title = stringResource(R.string.sound_ui_panel_title),
                            subtitle = if (cfg.uiSoundsOn) {
                                stringResource(R.string.sound_ui_panel_subtitle_on, (cfg.uiSoundsVolume * 100).roundToInt())
                            } else {
                                stringResource(R.string.sound_ui_panel_subtitle_off)
                            },
                            collapsible = true,
                            expanded = localUiSoundsExpanded,
                            onToggleExpanded = { localUiSoundsExpanded = !localUiSoundsExpanded },
                            collapseToggleTestTag = "sound_panel_toggle_local_ui_sounds",
                        ) {
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_chimes_title),
                                summary = stringResource(R.string.sound_ui_chimes_summary),
                                checked = cfg.uiSoundsOn,
                                onCheckedChange = { on -> host.setAudio { it.copy(uiSoundsOn = on) } },
                                modifier = Modifier.testTag("sound_ui_switch"),
                            )
                            ThemedLabeledSlider(
                                label = stringResource(R.string.sound_ui_chimes_volume_label),
                                value = cfg.uiSoundsVolume,
                                onValueChange = { v -> host.setAudio { it.copy(uiSoundsVolume = v) } },
                                enabled = cfg.uiSoundsOn,
                                unit = SliderValueUnit.PERCENT,
                                sliderModifier = Modifier.testTag("sound_ui_slider"),
                            )
                            ThemedHorizontalDivider()
                            ThemedSectionTitle(stringResource(R.string.sound_ui_categories_section))
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_category_chat_title),
                                summary = stringResource(R.string.sound_ui_category_chat_summary),
                                checked = cfg.chatSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.CHAT, on) } },
                                modifier = Modifier.testTag("sound_category_chat"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_category_im_groups_title),
                                summary = stringResource(R.string.sound_ui_category_im_groups_summary),
                                checked = cfg.imAndGroupSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.IM_AND_GROUPS, on) } },
                                modifier = Modifier.testTag("sound_category_im_groups"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_category_inventory_title),
                                summary = stringResource(R.string.sound_ui_category_inventory_summary),
                                checked = cfg.inventoryAndCommerceSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on ->
                                    host.setAudio { it.withCategoryEnabled(UiSoundCategory.INVENTORY_AND_COMMERCE, on) }
                                },
                                modifier = Modifier.testTag("sound_category_inventory_commerce"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_category_world_title),
                                summary = stringResource(R.string.sound_ui_category_world_summary),
                                checked = cfg.worldEventSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.WORLD_EVENTS, on) } },
                                modifier = Modifier.testTag("sound_category_world_events"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_category_camera_title),
                                summary = stringResource(R.string.sound_ui_category_camera_summary),
                                checked = cfg.cameraAndUiSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on -> host.setAudio { it.withCategoryEnabled(UiSoundCategory.CAMERA_AND_UI, on) } },
                                modifier = Modifier.testTag("sound_category_camera_ui"),
                            )
                            ThemedHorizontalDivider()
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_interaction_cues_title),
                                summary = stringResource(R.string.sound_ui_interaction_cues_summary),
                                checked = cfg.uiInteractionSoundsOn,
                                enabled = cfg.effectiveUiOn,
                                onCheckedChange = { on -> host.setAudio { it.copy(uiInteractionSoundsOn = on) } },
                                modifier = Modifier.testTag("sound_ui_interaction_switch"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.sound_ui_pack_theme_title),
                                summary = packThemeSummary,
                                checked = cfg.uiPackAudioThemeEnabled,
                                enabled = cfg.effectiveUiInteractionOn,
                                onCheckedChange = { on -> host.setAudio { it.copy(uiPackAudioThemeEnabled = on) } },
                                modifier = Modifier.testTag("sound_ui_pack_theme_switch"),
                            )
                            ThemedHorizontalDivider()
                            ThemedSectionTitle(stringResource(R.string.sound_ui_preview_section))
                            val silentToneLabel = stringResource(R.string.sound_notif_tone_silent)
                            val parentMutedLabel = stringResource(R.string.sound_ui_source_parent_muted)
                            val eventMutedLabel = stringResource(R.string.sound_ui_source_muted)
                            val chatPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.CHAT_MESSAGE,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            val imPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.IM_RECEIVED,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            val offerPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.OFFER_RECEIVED,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            val paymentPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.MONEY_INCREASE,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            val teleportPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.TELEPORT,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            val shutterPreviewState = UiSoundRowEffectiveState.resolve(
                                effect = UiSoundEffect.SNAPSHOT_SHUTTER,
                                settings = cfg,
                                notificationToneUris = notificationToneUris,
                            )
                            fun previewChipStateDescription(state: UiSoundRowEffectiveState): String? = when (state.source) {
                                UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE -> silentToneLabel
                                UiSoundEffectiveSource.PARENT_MUTED -> parentMutedLabel
                                UiSoundEffectiveSource.EVENT_MUTED -> eventMutedLabel
                                else -> null
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_chat),
                                    icon = if (chatPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.CHAT_MESSAGE)
                                    },
                                    enabled = chatPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(chatPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_chat"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_im),
                                    icon = if (imPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.IM_RECEIVED)
                                    },
                                    enabled = imPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(imPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_im"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_offer),
                                    icon = if (offerPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.OFFER_RECEIVED)
                                    },
                                    enabled = offerPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(offerPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_offer"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_payment),
                                    icon = if (paymentPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.MONEY_INCREASE)
                                    },
                                    enabled = paymentPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(paymentPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_payment"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_teleport),
                                    icon = if (teleportPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.TELEPORT)
                                    },
                                    enabled = teleportPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(teleportPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_tp"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_shutter),
                                    icon = if (shutterPreviewState.canPreview) LinkpointIcons.Media.Play else LinkpointIcons.Media.VolumeMuted,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.SNAPSHOT_SHUTTER)
                                    },
                                    enabled = shutterPreviewState.canPreview,
                                    stateDescription = previewChipStateDescription(shutterPreviewState),
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_shutter"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_preview_tab_drawer_cue),
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playInteraction(
                                            sound = UiInteractionSound.DRAWER_OPEN,
                                            navChrome = activePack.navChrome,
                                            userInitiated = true,
                                        )
                                    },
                                    enabled = cfg.effectiveUiInteractionOn,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_tab_drawer"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_preview_pack_switch_cue),
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playInteraction(
                                            sound = UiInteractionSound.LAYOUT_SWITCH,
                                            navChrome = activePack.navChrome,
                                            userInitiated = true,
                                        )
                                    },
                                    enabled = cfg.effectiveUiInteractionOn,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_pack_switch"),
                                )
                            }
                        }
                    }

                    item(key = SOUND_NOTIFICATIONS_PANEL_KEY) {
                        NotificationAlertsAndTonesPanel(
                            host = host,
                            collapsible = true,
                            expanded = notificationsExpanded,
                            onToggleExpanded = { notificationsExpanded = !notificationsExpanded },
                            collapseToggleTestTag = "sound_panel_toggle_notifications",
                        )
                    }

                    item(key = "spoken_readout") {
                        SpokenReadoutPanel(
                            host = host,
                            collapsible = true,
                            expanded = spokenReadoutExpanded,
                            onToggleExpanded = { spokenReadoutExpanded = !spokenReadoutExpanded },
                            collapseToggleTestTag = "sound_panel_toggle_spoken_readout",
                        )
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
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_media_filter_enable_title),
                                summary = stringResource(R.string.world_media_filter_enable_summary),
                                checked = cfg.mediaFilterEnabled,
                                onCheckedChange = { on -> host.setAudio { it.copy(mediaFilterEnabled = on) } },
                                modifier = Modifier.testTag("sound_media_filter_switch"),
                            )
                            ThemedButton(
                                onClick = { showManageMediaSites = true },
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
                                    mediaFilterSnapshot.allowedDomains.size,
                                    mediaFilterSnapshot.blockedDomains.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .testTag("sound_media_filter_counts"),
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
                                                        onClick = { host.parcelVideo.toggleMute() },
                                                        variant = ThemedButtonVariant.OUTLINED,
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
                                                ThemedButton(
                                                    onClick = {
                                                        val safeUrl = validatedExternalParcelMediaUrl(media.url)
                                                        if (safeUrl != null) {
                                                            val evaluation =
                                                                host.evaluateMediaDomain(
                                                                    url = safeUrl,
                                                                    source = MediaFilterSource.PARCEL_MEDIA,
                                                                )
                                                            if (evaluation == MediaDomainEvaluation.ALLOWED) {
                                                                val _ =
                                                                    runCatching {
                                                                        ctx.startActivity(
                                                                            Intent(
                                                                                Intent.ACTION_VIEW,
                                                                                safeUrl.toUri(),
                                                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                                        )
                                                                    }
                                                            }
                                                        }
                                                    },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("sound_media_open_externally"),
                                                    variant = ThemedButtonVariant.OUTLINED,
                                                ) {
                                                    Text(stringResource(R.string.world_sound_open_externally))
                                                }
                                            }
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
