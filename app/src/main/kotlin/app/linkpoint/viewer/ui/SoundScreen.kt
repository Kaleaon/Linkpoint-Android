package app.linkpoint.viewer.ui

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.PlayerView
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.SoundExplorerFilter
import app.linkpoint.core.audio.SoundHistoryEntry
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.audio.filterSoundHistory
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SpokenReadoutChannel
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.audio.UiSoundCategory
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.media.MediaPlayerRole
import app.linkpoint.viewer.media.PreCastValidationResult
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveUiAudioProfile
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

internal const val SOUND_VOICE_PANEL_KEY = "voice_sheet"
internal const val SOUND_UI_SOUNDS_PANEL_KEY = "local_ui_sounds"
internal const val SOUND_NOTIFICATIONS_PANEL_KEY = "sound_notifications_panel"
internal const val SOUND_LOCAL_3D_PANEL_KEY = "sound_local_3d_panel"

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
    val bookmarks by host.parcelAudio.bookmarks.collectAsStateWithLifecycle()
    val recentTracks by host.parcelAudio.trackJournal.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val playback by host.session.mediaPlayback.collectAsStateWithLifecycle()
    val notificationToneUris by host.notificationToneUris.collectAsStateWithLifecycle()
    val castState by host.castCoordinator.routeState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val performUiAudio = rememberUiAudioPerformer()
    val scope = rememberCoroutineScope()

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
    var selectedTab by rememberSaveable { mutableStateOf(SoundScreenTab.MIXER) }
    var parcelMusicExpanded by rememberSaveable { mutableStateOf(false) }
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
            selectedTab = SoundScreenTab.MIXER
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

    Column(Modifier.fillMaxSize()) {
        SoundScreenTabStrip(
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
        )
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
                                    host.soundController.resetSourceOverrides()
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
                            val chatToneSilent = Prefs.isSilentNotificationTone(
                                notificationToneUris[BackgroundNotificationChannel.LOCAL_CHAT],
                            )
                            val imToneSilent = Prefs.isSilentNotificationTone(
                                notificationToneUris[BackgroundNotificationChannel.PRIVATE_IM],
                            )
                            val offerToneSilent = Prefs.isSilentNotificationTone(
                                notificationToneUris[BackgroundNotificationChannel.INVENTORY_OFFERS],
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_chat),
                                    icon = if (chatToneSilent) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.CHAT_MESSAGE)
                                    },
                                    enabled = cfg.effectiveUiOn && !chatToneSilent,
                                    stateDescription = if (chatToneSilent) silentToneLabel else null,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_chat"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_im),
                                    icon = if (imToneSilent) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.IM_RECEIVED)
                                    },
                                    enabled = cfg.effectiveUiOn && !imToneSilent,
                                    stateDescription = if (imToneSilent) silentToneLabel else null,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_im"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_offer),
                                    icon = if (offerToneSilent) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.OFFER_RECEIVED)
                                    },
                                    enabled = cfg.effectiveUiOn && !offerToneSilent,
                                    stateDescription = if (offerToneSilent) silentToneLabel else null,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_offer"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_payment),
                                    icon = LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.MONEY_INCREASE)
                                    },
                                    enabled = cfg.effectiveUiOn,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_payment"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_teleport),
                                    icon = LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.TELEPORT)
                                    },
                                    enabled = cfg.effectiveUiOn,
                                    playInteractionSound = false,
                                    modifier = Modifier.testTag("sound_test_tp"),
                                )
                                ThemedChip(
                                    label = stringResource(R.string.sound_ui_preview_shutter),
                                    icon = LinkpointIcons.Media.Play,
                                    onClick = {
                                        host.stopNotificationTonePreview()
                                        host.uiSounds.playPreview(UiSoundEffect.SNAPSHOT_SHUTTER)
                                    },
                                    enabled = cfg.effectiveUiOn,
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
                                Text(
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
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.linkpointPoliteStatus(),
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
                                    val externalUrl = validatedExternalParcelMediaUrl(media.url)
                                    if (isVideo || externalUrl != null) {
                                        ThemedFlowActionRow {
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
                                            if (isVideo) {
                                                ThemedButton(
                                                    onClick = {
                                                        val evaluation =
                                                            host.evaluateMediaDomain(
                                                                url = media.url,
                                                                source = MediaFilterSource.PARCEL_MEDIA,
                                                            )
                                                        if (evaluation == MediaDomainEvaluation.ALLOWED) {
                                                            videoPlayerUrl = media.url
                                                        }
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
    )
}

@Composable
private fun ParcelMusicStreamPanel(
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
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val activeUrl = audio.activeMusicUrl
    val meta = audio.musicMeta
    val musicStatusLabel = statusText(audio.music, audio.musicMessage, cfg.effectiveMusicOn)
    ThemedToolPanel(
        title = stringResource(R.string.world_sound_parcel_music_title),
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
            ActiveCastRouteStrip(
                castState = castState,
                onTogglePlayPause = { host.castCoordinator.togglePlayPauseRemote() },
                onStop = { host.castCoordinator.stopRemote() },
                onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                onDisconnect = { host.castCoordinator.disconnect() },
                testTagPrefix = "sound_music_cast_strip",
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.settings_sound_music_stream_title),
                summary = stringResource(R.string.settings_sound_music_stream_summary),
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
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(R.string.settings_sound_reconnect_stream_cd))
                }
            }
        }
        if (audio.meteredPaused) {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.sound_metered_audio_paused_notice),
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
                        Text(stringResource(R.string.sound_metered_audio_play_anyway))
                    }
                },
            )
        }
        ThemedLabeledSlider(
            label = stringResource(R.string.world_sound_music_volume_label),
            value = cfg.musicVolume,
            onValueChange = { v -> host.setAudio { it.copy(musicVolume = v) } },
            enabled = cfg.effectiveMusicOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("sound_music_slider"),
        )
        Text(
            text = stringResource(R.string.world_sound_stream_status, musicStatusLabel),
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
                    Icons.Filled.MusicNote,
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
                    stringResource(R.string.world_sound_custom_override_url, audio.customMusicUrl)
                }

                parcelMusic != null -> {
                    stringResource(R.string.world_sound_parcel_stream_url, parcelMusic)
                }

                else -> {
                    stringResource(R.string.world_sound_no_music_stream_hint)
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedHorizontalDivider()
        val isInvalidUrl =
            customUrlDraft.isNotBlank() && !StreamUrlResolver.isPlayableHttpUrl(customUrlDraft)
        val customStreamError =
            if (isInvalidUrl) {
                stringResource(R.string.world_sound_enter_an_http_or_https)
            } else {
                null
            }
        ThemedTextField(
            value = customUrlDraft,
            onValueChange = onCustomUrlDraftChange,
            label = { Text(stringResource(R.string.world_sound_custom_stream_url_override_optional)) },
            placeholder = { Text(stringResource(R.string.world_sound_https_stream_example_com_listen)) },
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
                Text(stringResource(R.string.world_sound_play_stream))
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
                Text(stringResource(R.string.world_sound_save_bookmark))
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
                    Text(stringResource(R.string.world_sound_use_parcel_stream))
                }
            }
        }
        ThemedHorizontalDivider()
        StreamBookmarksSection(
            bookmarks = bookmarks,
            onPlay = { bookmark -> val _ = host.parcelAudio.playBookmark(bookmark.id) },
            onRename = onRequestBookmarkRename,
            onDelete = { bookmark -> val _ = host.parcelAudio.removeBookmark(bookmark.id) },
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
            LocalizedContextProvider.wrap(ctx).getString(R.string.world_sound_track_copy),
            clean,
        ),
    )
}

private fun shareTrackTitle(ctx: Context, title: String, station: String?) {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return
    val cleanStation = station?.trim()?.takeIf { it.isNotEmpty() }
    val shareText = if (cleanStation != null) "$cleanTitle · $cleanStation" else cleanTitle
    val chooserTitle = LocalizedContextProvider.wrap(ctx).getString(R.string.world_sound_track_share_chooser)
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
                label = stringResource(R.string.world_sound_track_copy),
                icon = LinkpointIcons.Action.Copy,
                onClick = { onCopy(cleanTrack) },
                modifier = Modifier.testTag("sound_track_copy"),
            )
            ThemedChip(
                label = stringResource(R.string.world_sound_track_share),
                icon = LinkpointIcons.Action.Share,
                onClick = { onShare(cleanTrack, station) },
                modifier = Modifier.testTag("sound_track_share"),
            )
            ThemedChip(
                label = stringResource(R.string.world_sound_track_search),
                icon = LinkpointIcons.Action.Search,
                onClick = { onSearch(cleanTrack) },
                modifier = Modifier.testTag("sound_track_search"),
            )
        }
        if (playableUrl != null) {
            ThemedChip(
                label = stringResource(R.string.world_sound_bookmark_stream),
                icon = LinkpointIcons.World.Bookmark,
                onClick = { onBookmarkStream(playableUrl) },
                modifier = Modifier.testTag("sound_track_bookmark_stream"),
            )
        }
        ThemedChip(
            label = stringResource(R.string.world_sound_open_performance_deck),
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sound_bookmarks_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSectionTitle(stringResource(R.string.world_sound_bookmarks_title))
        if (bookmarks.isEmpty()) {
            Text(
                text = stringResource(R.string.world_sound_bookmarks_empty),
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
                            contentDescription = stringResource(R.string.world_sound_bookmark_play_cd, bookmark.label),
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
                                contentDescription = stringResource(R.string.world_sound_bookmark_more_cd, bookmark.label),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.testTag("sound_bookmark_menu_${bookmark.id}"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_places_action_rename)) },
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
                                text = { Text(stringResource(R.string.world_places_action_delete)) },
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sound_recent_tracks_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.world_sound_recent_tracks_title),
                modifier = Modifier.weight(1f),
            )
            if (tracks.isNotEmpty()) {
                ThemedButton(
                    onClick = onRequestClear,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_recent_tracks_clear"),
                ) {
                    Text(stringResource(R.string.world_sound_recent_tracks_clear))
                }
            }
        }
        if (tracks.isEmpty()) {
            Text(
                text = stringResource(R.string.world_sound_recent_tracks_empty),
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
                            contentDescription = stringResource(R.string.world_sound_track_copy_cd, entry.title),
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
                                contentDescription = stringResource(R.string.world_sound_track_more_cd, entry.title),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.testTag("sound_recent_track_menu_${entry.id}"),
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_sound_track_share)) },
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
                                text = { Text(stringResource(R.string.world_sound_track_search)) },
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
private fun SoundStreamLibraryDialogs(
    pendingBookmarkAdd: Pair<String, String>?,
    pendingBookmarkRename: StreamBookmark?,
    pendingClearTracks: Boolean,
    onConfirmAdd: (String, String) -> Unit,
    onDismissAdd: () -> Unit,
    onConfirmRename: (StreamBookmark, String) -> Unit,
    onDismissRename: () -> Unit,
    onConfirmClearTracks: () -> Unit,
    onDismissClearTracks: () -> Unit,
) {
    pendingBookmarkAdd?.let { (suggestedLabel, url) ->
        BookmarkEditDialog(
            title = stringResource(R.string.world_sound_bookmark_dialog_add_title),
            initialLabel = suggestedLabel,
            urlSubtitle = url,
            onConfirm = { label -> onConfirmAdd(label, url) },
            onDismiss = onDismissAdd,
        )
    }

    pendingBookmarkRename?.let { bookmark ->
        BookmarkEditDialog(
            title = stringResource(R.string.world_sound_bookmark_dialog_rename_title),
            initialLabel = bookmark.label,
            urlSubtitle = bookmark.url,
            onConfirm = { newLabel -> onConfirmRename(bookmark, newLabel) },
            onDismiss = onDismissRename,
        )
    }

    if (pendingClearTracks) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_sound_recent_tracks_clear_title),
            message = stringResource(R.string.world_sound_recent_tracks_clear_message),
            confirmLabel = stringResource(R.string.world_sound_recent_tracks_clear),
            onConfirm = onConfirmClearTracks,
            onDismiss = onDismissClearTracks,
            confirmTestTag = "sound_recent_tracks_clear_confirm",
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
                Text(stringResource(R.string.world_sound_bookmark_save_action))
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
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = labelDraft,
            onValueChange = { labelDraft = it },
            label = { Text(stringResource(R.string.world_sound_bookmark_label_field)) },
            placeholder = { Text(stringResource(R.string.world_sound_bookmark_label_placeholder)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sound_bookmark_label_input"),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun ParcelVideoPlayerDialog(
    host: ViewerHost,
    url: String,
    volume: Float,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val streamingCacheGeneration by host.streamingCacheGeneration.collectAsStateWithLifecycle()
    val castState by host.castCoordinator.routeState.collectAsStateWithLifecycle()
    var errorMessage by remember(url, activeGridCacheKey, streamingCacheGeneration) {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(Unit) {
        host.castCoordinator.initializeIfAvailable()
    }
    val openCastPicker = rememberCastRoutePickerLauncher(
        isConnected = castState.isConnected,
        onEnsureInitialized = { host.castCoordinator.initializeIfAvailable() },
    )
    val exo =
        remember(url, activeGridCacheKey, streamingCacheGeneration) {
            val dsFactory =
                host.streamingCache.buildMediaDataSourceFactory(
                    "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)",
                )
            host.mediaPlayerFactory
                .createPlayer(
                    context = ctx,
                    role = MediaPlayerRole.VIDEO_OVERLAY,
                    dataSourceFactory = dsFactory,
                ).apply {
                    this.volume = volume.coerceIn(0f, 1f)
                    addListener(
                        object : Player.Listener {
                            override fun onPlayerError(error: PlaybackException) {
                                var cur: Throwable? = error
                                var code: Int? = null
                                while (cur != null) {
                                    if (cur is HttpDataSource.InvalidResponseCodeException) {
                                        code = cur.responseCode
                                        break
                                    }
                                    cur = cur.cause
                                }
                                errorMessage =
                                    if (code != null) {
                                        LocalizedContextProvider.wrap(ctx).getString(
                                            R.string.world_sound_video_stream_unavailable_http,
                                            code,
                                        )
                                    } else {
                                        LocalizedContextProvider.wrap(ctx).getString(
                                            R.string.world_sound_video_playback_error,
                                            error.errorCodeName,
                                        )
                                    }
                            }
                        },
                    )
                    setMediaItem(MediaItem.fromUri(url.toUri()))
                    playWhenReady = !castState.isConnected
                    prepare()
                }
        }
    LaunchedEffect(castState.isConnected, url) {
        if (castState.isConnected) {
            exo.playWhenReady = false
            exo.pause()
            val result = host.castCoordinator.castMedia(
                rawUrl = url,
                source = CastMediaSource.PARCEL_VIDEO,
                isVideo = true,
                domainFilterEvaluator = { candidate ->
                    host.evaluateMediaDomain(candidate, MediaFilterSource.PARCEL_MEDIA)
                },
            )
            if (result is PreCastValidationResult.Rejected) {
                errorMessage = result.detail ?: result.reason.name
            }
        }
    }
    BindExoPlayerOverlayAudio(
        player = exo,
        targetVolume = volume,
        audioFocusCoordinator = host.audioFocusCoordinator,
    )
    DisposableEffect(exo) {
        onDispose {
            if (host.mediaPlayerFactory.unregisterIfActive(exo)) {
                val _ = runCatching { exo.stop() }
                val _ = runCatching { exo.clearMediaItems() }
                val _ = runCatching { exo.release() }
            }
        }
    }
    ThemedDialog(
        title = stringResource(R.string.world_sound_parcel_video_stream_title),
        subtitle = url,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        maxWidth = 640.dp,
        applyReadingMeasure = false,
        modifier = Modifier.testTag("parcel_video_dialog"),
        dismissButton = {
            CastRouteButton(
                castState = castState,
                onClick = openCastPicker,
                testTag = "parcel_video_cast_button",
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.world_sound_close_player))
            }
        },
    ) {
        errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier =
                Modifier
                    .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .linkpointPoliteStatus(),
            )
        }
        if (castState.isConnected) {
            ActiveCastRouteStrip(
                castState = castState,
                onTogglePlayPause = { host.castCoordinator.togglePlayPauseRemote() },
                onStop = { host.castCoordinator.stopRemote() },
                onVolumeChange = { host.castCoordinator.setRemoteVolume(it) },
                onDisconnect = { host.castCoordinator.disconnect() },
                testTagPrefix = "parcel_video_cast_strip",
            )
        } else {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        player = exo
                        useController = true
                    }
                },
                update = { view ->
                    if (view.player !== exo) {
                        view.player = exo
                    }
                },
                modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            )
        }
    }
}

internal fun validatedExternalParcelMediaUrl(url: String): String? {
    val trimmed = url.trim()
    return if (StreamUrlResolver.isPlayableHttpUrl(trimmed)) trimmed else null
}

private fun isLikelyVideoUrl(
    url: String,
    mime: String,
): Boolean {
    val m = mime.lowercase()
    val u = url.lowercase()
    return m.startsWith("video/") ||
        u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".m3u8") || u.endsWith(".mov") || u.endsWith(".mkv")
}

@Composable
private fun statusText(
    s: StreamStatus,
    message: String?,
    enabled: Boolean,
) = when {
    !enabled -> stringResource(R.string.world_sound_stream_status_off_muted)
    s == StreamStatus.ERROR -> message ?: stringResource(R.string.world_sound_stream_status_could_not_play)
    s == StreamStatus.PREPARING -> message ?: stringResource(R.string.world_sound_stream_status_connecting)
    s == StreamStatus.PLAYING -> stringResource(R.string.world_sound_stream_status_playing)
    s == StreamStatus.PAUSED -> stringResource(R.string.world_sound_stream_status_paused)
    else -> message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_sound_stream_status_idle)
}

internal fun formatSoundExplorerTime(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = if (timestampMs <= 0L) {
    "—"
} else {
    runCatching {
        LocaleFormatters.formatLocalizedTime(
            timestampMs = timestampMs,
            zoneId = zoneId,
            locale = locale,
        )
    }.getOrDefault("—")
}

@Composable
internal fun LiveSpatialMixerSection(
    activeSources: List<ActiveSoundInfo>,
    overrides: SoundSourceOverrides,
    onSetSourceGain: (UUID, Float) -> Unit,
    onToggleSessionMute: (UUID) -> Unit,
    onResetAllOverrides: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val avatarCategoryLabel = stringResource(R.string.world_sound_explorer_category_avatar)
    val objectCategoryLabel = stringResource(R.string.world_sound_explorer_category_object)
    val loopingLabel = stringResource(R.string.world_sound_explorer_looping)
    val oneShotLabel = stringResource(R.string.world_sound_explorer_one_shot)
    val loudnessBarLabel = stringResource(R.string.world_sound_live_mixer_loudness_label)
    val muteSessionLabel = stringResource(R.string.world_sound_live_mixer_mute_session)
    val unmuteSessionLabel = stringResource(R.string.world_sound_live_mixer_unmute_session)
    val mutedBadgeLabel = stringResource(R.string.world_sound_live_mixer_muted_badge)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_spatial_mixer_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.world_sound_live_mixer_title),
                style = MaterialTheme.typography.labelLarge,
            )
            if (overrides.hasOverrides) {
                ThemedButton(
                    onClick = onResetAllOverrides,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("live_spatial_mixer_reset_all"),
                ) {
                    Text(stringResource(R.string.world_sound_live_mixer_reset_all))
                }
            }
        }

        Text(
            text = stringResource(R.string.world_sound_live_mixer_session_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        if (activeSources.isEmpty()) {
            Text(
                text = stringResource(R.string.world_sound_live_mixer_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("live_spatial_mixer_empty"),
            )
        } else {
            for (source in activeSources) {
                val sourceKey = source.sourceKey
                val isMuted = overrides.isMuted(sourceKey)
                val effectiveGain = if (isMuted) 0f else overrides.gainFor(sourceKey).coerceIn(0f, 1f)
                val gainPercent = (effectiveGain * 100f).roundToInt().coerceIn(0, 100)
                val categoryText = when (source.sourceCategory) {
                    SoundSourceCategory.AVATAR -> avatarCategoryLabel
                    SoundSourceCategory.OBJECT -> objectCategoryLabel
                }
                val modeText = if (source.looping) loopingLabel else oneShotLabel
                val distanceText = LocaleFormatters.formatMeters(source.distanceMeters.coerceAtLeast(0f), locale = activeLocale)
                val subtitle = if (isMuted) {
                    "$categoryText · $modeText · $distanceText · $mutedBadgeLabel"
                } else {
                    "$categoryText · $modeText · $distanceText"
                }
                val sliderContentDescription = stringResource(
                    R.string.world_sound_live_mixer_source_volume_cd,
                    source.label,
                )
                val sliderStateDesc = if (isMuted) mutedBadgeLabel else "$gainPercent%"

                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_mixer_row_$sourceKey"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = source.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isMuted) cs.error else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedIconButton(
                                onClick = { onToggleSessionMute(sourceKey) },
                                playInteractionSound = false,
                                modifier = Modifier
                                    .defaultMinSize(48.dp, 48.dp)
                                    .testTag("live_mixer_mute_$sourceKey"),
                            ) {
                                Icon(
                                    imageVector = if (isMuted) {
                                        LinkpointIcons.Media.VolumeMuted
                                    } else {
                                        LinkpointIcons.Media.VolumeOn
                                    },
                                    contentDescription = if (isMuted) {
                                        unmuteSessionLabel
                                    } else {
                                        muteSessionLabel
                                    },
                                    tint = if (isMuted) cs.error else cs.primary,
                                )
                            }
                        }

                        SegmentedMeter(
                            value = if (isMuted) 0f else source.loudness.coerceIn(0f, 1f) * 100f,
                            min = 0f,
                            max = 100f,
                            segments = 12,
                            isLive = !isMuted,
                            contentDescription = "$loudnessBarLabel: ${(source.loudness.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("live_mixer_meter_$sourceKey"),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("live_mixer_slider_$sourceKey"),
                                contentAlignment = Alignment.Center,
                            ) {
                                ThemedSlider(
                                    value = effectiveGain,
                                    onValueChange = { nextGain -> onSetSourceGain(sourceKey, nextGain) },
                                    valueRange = 0f..1f,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics {
                                            contentDescription = sliderContentDescription
                                            stateDescription = sliderStateDesc
                                        },
                                )
                            }
                            Text(
                                text = "$gainPercent%",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = if (isMuted) cs.error else cs.onSurface,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 44.dp)
                                    .testTag("live_mixer_percent_$sourceKey"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SoundExplorerSection(
    entries: List<SoundHistoryEntry>,
    activeChannelCount: Int,
    logPaused: Boolean,
    previewingSoundId: UUID?,
    blacklistedSoundIds: Set<UUID>,
    permanentBlacklistedSoundIds: Set<UUID>,
    selfAvatarId: UUID?,
    onTogglePauseLog: (Boolean) -> Unit,
    onStopAllSounds: () -> Unit,
    onPlayLocally: (UUID) -> Unit,
    onStopLocally: () -> Unit,
    onLookAt: (SoundHistoryEntry) -> Unit,
    onStopSound: (UUID) -> Unit,
    onBlacklistTemporary: (SoundHistoryEntry) -> Unit,
    onBlacklistPermanent: (SoundHistoryEntry) -> Unit,
    onMuteSource: (SoundHistoryEntry) -> Unit,
    onCopySoundUuid: (UUID) -> Unit,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    var sourceFilter by rememberSaveable { mutableStateOf(SoundExplorerFilter.ALL) }
    var deduplicateRepeated by rememberSaveable { mutableStateOf(false) }
    var expandedEntryId by rememberSaveable { mutableStateOf<Long?>(null) }

    val displayedEntries = remember(entries, sourceFilter, deduplicateRepeated) {
        filterSoundHistory(
            entries = entries,
            filter = sourceFilter,
            deduplicateRepeatedAssets = deduplicateRepeated,
        )
    }

    val density = LocalLinkpointLook.current.densityTokens

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sound_explorer_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.world_sound_explorer_title),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.world_sound_explorer_summary,
                    activeChannelCount,
                    activeChannelCount,
                    entries.size,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("sound_explorer_summary"),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                selected = logPaused,
                onClick = { onTogglePauseLog(!logPaused) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Media.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(stringResource(R.string.world_sound_explorer_pause_log)) },
                modifier = Modifier.testTag("sound_explorer_pause_log"),
            )
            ThemedButton(
                onClick = onStopAllSounds,
                enabled = activeChannelCount > 0,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_explorer_stop_all"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Stop,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.world_sound_explorer_stop_all))
            }
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.ALL,
                onClick = { sourceFilter = SoundExplorerFilter.ALL },
                label = { Text(stringResource(R.string.world_sound_explorer_filter_all)) },
                modifier = Modifier.testTag("sound_explorer_filter_all"),
            )
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.AVATARS,
                onClick = { sourceFilter = SoundExplorerFilter.AVATARS },
                label = { Text(stringResource(R.string.world_sound_explorer_filter_avatars)) },
                modifier = Modifier.testTag("sound_explorer_filter_avatars"),
            )
            ThemedChip(
                selected = sourceFilter == SoundExplorerFilter.OBJECTS,
                onClick = { sourceFilter = SoundExplorerFilter.OBJECTS },
                label = { Text(stringResource(R.string.world_sound_explorer_filter_objects)) },
                modifier = Modifier.testTag("sound_explorer_filter_objects"),
            )
            ThemedChip(
                selected = deduplicateRepeated,
                onClick = { deduplicateRepeated = !deduplicateRepeated },
                label = { Text(stringResource(R.string.world_sound_explorer_repeated_asset)) },
                modifier = Modifier.testTag("sound_explorer_deduplicate"),
            )
        }

        if (displayedEntries.isEmpty()) {
            Text(
                text = stringResource(
                    if (entries.isEmpty()) {
                        R.string.world_sound_explorer_empty
                    } else {
                        R.string.world_sound_explorer_empty_filtered
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("sound_explorer_empty"),
            )
        } else {
            val expandedStateLabel = stringResource(R.string.world_action_accordion_expanded)
            val collapsedStateLabel = stringResource(R.string.world_action_accordion_collapsed)
            val expandDetailsLabel = stringResource(R.string.world_sound_explorer_expand_details)
            val collapseDetailsLabel = stringResource(R.string.world_sound_explorer_collapse_details)
            for (entry in displayedEntries) {
                val isExpanded = expandedEntryId == entry.id
                val isPreviewing = previewingSoundId == entry.soundId
                val isBlacklisted = entry.soundId in blacklistedSoundIds
                val isPermanentBlacklisted = entry.soundId in permanentBlacklistedSoundIds
                val isValidBlacklistTarget = AssetBlacklistStore.isValidTarget(entry.soundId, selfAvatarId)
                val categoryLabel = stringResource(
                    if (entry.sourceCategory == SoundSourceCategory.AVATAR) {
                        R.string.world_sound_explorer_category_avatar
                    } else {
                        R.string.world_sound_explorer_category_object
                    },
                )
                val statusLabel = stringResource(
                    if (entry.active) {
                        R.string.world_sound_explorer_status_active
                    } else {
                        R.string.world_sound_explorer_status_finished
                    },
                )
                val playbackTypeLabel = stringResource(
                    if (entry.looping) {
                        R.string.world_sound_explorer_looping
                    } else {
                        R.string.world_sound_explorer_one_shot
                    },
                )
                val blacklistedLabel = stringResource(R.string.world_sound_explorer_blacklisted)
                val timeLabel = formatSoundExplorerTime(entry.timestampMs, locale = activeLocale)
                val distanceLabel = stringResource(
                    R.string.world_unit_meters_format,
                    LocaleFormatters.formatDecimal(entry.distanceMeters, decimals = 1, locale = activeLocale),
                )
                val metadataLine = buildString {
                    append(categoryLabel)
                    append(" · ")
                    append(statusLabel)
                    append(" · ")
                    append(playbackTypeLabel)
                    append(" · ")
                    append(distanceLabel)
                    append(" · ")
                    append(timeLabel)
                    if (isBlacklisted) {
                        append(" · ")
                        append(blacklistedLabel)
                    }
                }

                ThemedSurface(
                    containerColor = if (isExpanded) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .audioClickable(
                                    role = Role.Button,
                                    onClickLabel = if (isExpanded) collapseDetailsLabel else expandDetailsLabel,
                                    sound = UiInteractionSound.SELECTION_TICK,
                                ) {
                                    expandedEntryId = if (isExpanded) null else entry.id
                                }
                                .semantics(mergeDescendants = true) {
                                    stateDescription = if (isExpanded) expandedStateLabel else collapsedStateLabel
                                }
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing)
                                .testTag("sound_explorer_row_${entry.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.AudioEqualizer,
                                contentDescription = null,
                                tint = if (entry.active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (entry.active) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = metadataLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isBlacklisted) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedIconButton(
                                onClick = {
                                    if (isPreviewing) {
                                        onStopLocally()
                                    } else {
                                        onPlayLocally(entry.soundId)
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(48.dp, 48.dp)
                                    .testTag("sound_explorer_quick_preview_${entry.id}"),
                                playInteractionSound = false,
                            ) {
                                Icon(
                                    imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                    contentDescription = stringResource(
                                        if (isPreviewing) {
                                            R.string.world_sound_explorer_stop_locally
                                        } else {
                                            R.string.world_sound_explorer_play_locally
                                        },
                                    ),
                                )
                            }
                        }

                        if (isExpanded) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = density.cardPadding,
                                        end = density.cardPadding,
                                        bottom = density.cardPadding,
                                    )
                                    .testTag("sound_explorer_actions_${entry.id}"),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedButton(
                                    onClick = {
                                        if (isPreviewing) {
                                            onStopLocally()
                                        } else {
                                            onPlayLocally(entry.soundId)
                                        }
                                    },
                                    checked = isPreviewing,
                                    variant = if (isPreviewing) {
                                        ThemedButtonVariant.PRIMARY
                                    } else {
                                        ThemedButtonVariant.OUTLINED
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag(
                                            if (isPreviewing) {
                                                "sound_explorer_stop_local_${entry.id}"
                                            } else {
                                                "sound_explorer_play_local_${entry.id}"
                                            },
                                        ),
                                    playInteractionSound = false,
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(
                                        stringResource(
                                            if (isPreviewing) {
                                                R.string.world_sound_explorer_stop_locally
                                            } else {
                                                R.string.world_sound_explorer_play_locally
                                            },
                                        ),
                                    )
                                }

                                ThemedButton(
                                    onClick = { onLookAt(entry) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_look_at_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.World.FocusCamera,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(R.string.world_sound_explorer_look_at))
                                }

                                ThemedButton(
                                    onClick = { onStopSound(entry.soundId) },
                                    enabled = entry.active,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_stop_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(R.string.world_sound_explorer_stop))
                                }

                                ThemedButton(
                                    onClick = { onBlacklistTemporary(entry) },
                                    enabled = isValidBlacklistTarget && !isBlacklisted,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_blacklist_temp_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.BlockBan,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(R.string.world_sound_explorer_blacklist_temp))
                                }

                                ThemedButton(
                                    onClick = { onBlacklistPermanent(entry) },
                                    enabled = isValidBlacklistTarget && !isPermanentBlacklisted,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_blacklist_perm_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.BlockBan,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(R.string.world_sound_explorer_blacklist_perm))
                                }

                                val muteTarget = entry.objectId ?: entry.ownerId
                                if (muteTarget != null) {
                                    ThemedButton(
                                        onClick = { onMuteSource(entry) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("sound_explorer_mute_source_${entry.id}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Media.VolumeMuted,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(R.string.world_sound_explorer_mute_source))
                                    }
                                }

                                ThemedButton(
                                    onClick = { onCopySoundUuid(entry.soundId) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("sound_explorer_copy_uuid_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Copy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(R.string.world_sound_explorer_copy_uuid))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioStreamingCachePanel(
    host: ViewerHost,
    onRequestClearBucket: (CacheBucket) -> Unit,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val overview by host.cacheOverview.collectAsStateWithLifecycle()
    val soundStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.SOUNDS }
    val streamStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.STREAMING }
    LaunchedEffect(Unit) { host.refreshCacheOverview() }
    ThemedToolPanel(
        title = stringResource(R.string.world_sound_disk_caches_panel_title),
        subtitle = stringResource(
            R.string.world_sound_disk_caches_panel_subtitle,
            AssetCacheManager.formatBytes(overview.totalLimitBytes),
        ),
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    ) {
        Text(
            stringResource(
                R.string.world_sound_local_sounds,
                AssetCacheManager.formatBytes(soundStats?.bytesUsed ?: 0L),
                AssetCacheManager.formatBytes(soundStats?.limitBytes ?: 0L),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(
                R.string.world_sound_streaming_media,
                AssetCacheManager.formatBytes(streamStats?.bytesUsed ?: 0L),
                AssetCacheManager.formatBytes(streamStats?.limitBytes ?: 0L),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        ThemedFlowActionRow {
            ThemedButton(
                onClick = { onRequestClearBucket(CacheBucket.SOUNDS) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_clear_sounds_cache"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(R.string.world_sound_clear_sounds)) }
            ThemedButton(
                onClick = { onRequestClearBucket(CacheBucket.STREAMING) },
                modifier =
                Modifier
                    .defaultMinSize(
                        minHeight = 48.dp,
                    ).testTag("sound_clear_streaming_cache"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(R.string.world_sound_clear_streams)) }
        }
    }
}

@Composable
internal fun SpokenReadoutPanel(
    host: ViewerHost,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val cfg by host.audioSettings.collectAsStateWithLifecycle()
    val spokenReadoutState by host.spokenReadout.state.collectAsStateWithLifecycle()
    val readoutSubtitle = when {
        !cfg.spokenReadoutEnabled -> stringResource(R.string.sound_spoken_readout_subtitle_off)

        spokenReadoutState.isMuted -> stringResource(R.string.sound_spoken_readout_subtitle_muted)

        else -> stringResource(
            R.string.sound_spoken_readout_subtitle_active,
            (cfg.spokenReadoutVolume * 100).roundToInt(),
        )
    }
    ThemedToolPanel(
        title = stringResource(R.string.sound_spoken_readout_panel_title),
        subtitle = readoutSubtitle,
        accentColor = MaterialTheme.colorScheme.tertiary,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.sound_spoken_readout_enable_title),
            summary = stringResource(R.string.sound_spoken_readout_enable_summary),
            checked = cfg.spokenReadoutEnabled,
            onCheckedChange = { enabled -> host.setAudio { it.copy(spokenReadoutEnabled = enabled) } },
            modifier = Modifier.testTag("sound_spoken_readout_switch"),
        )
        if (spokenReadoutState.engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE) {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.sound_spoken_readout_tts_unavailable_notice),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("sound_spoken_readout_tts_unavailable_banner"),
            )
        } else if (spokenReadoutState.engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING ||
            spokenReadoutState.lastMissingLocaleTag != null
        ) {
            val missingTag = spokenReadoutState.lastMissingLocaleTag ?: activeLocale.toLanguageTag()
            ThemedInlineStatusBanner(
                message = stringResource(R.string.sound_spoken_readout_tts_language_missing_notice, missingTag),
                tone = StatusBadgeTone.WARNING,
                icon = LinkpointIcons.Status.Info,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("sound_spoken_readout_tts_language_missing_banner"),
            )
        }
        ThemedLabeledSlider(
            label = stringResource(R.string.sound_spoken_readout_volume_label),
            value = cfg.spokenReadoutVolume,
            onValueChange = { v -> host.setAudio { it.copy(spokenReadoutVolume = v) } },
            enabled = cfg.effectiveSpokenReadoutOn,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("sound_spoken_readout_volume_slider"),
        )
        val rateTemplate = stringResource(R.string.settings_controls_unit_multiplier)
        ThemedLabeledSlider(
            label = stringResource(R.string.sound_spoken_readout_rate_label),
            value = cfg.spokenReadoutRate,
            onValueChange = { v -> host.setAudio { it.copy(spokenReadoutRate = v) } },
            valueRange = 0.5f..2.0f,
            enabled = cfg.effectiveSpokenReadoutOn,
            valueFormatter = { v -> LocaleFormatters.formatMultiplier(v, template = rateTemplate, locale = activeLocale) },
            sliderModifier = Modifier.testTag("sound_spoken_readout_rate_slider"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.sound_spoken_readout_headset_only_title),
            summary = stringResource(R.string.sound_spoken_readout_headset_only_summary),
            checked = cfg.spokenReadoutHeadsetOnly,
            enabled = cfg.spokenReadoutEnabled,
            onCheckedChange = { headsetOnly -> host.setAudio { it.copy(spokenReadoutHeadsetOnly = headsetOnly) } },
            modifier = Modifier.testTag("sound_spoken_readout_headset_only"),
        )
        ThemedSectionTitle(stringResource(R.string.sound_spoken_readout_channels_title))
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            val channels = listOf(
                Triple(SpokenReadoutChannel.LOCAL_CHAT, R.string.sound_spoken_readout_channel_local_chat, "local_chat"),
                Triple(SpokenReadoutChannel.PRIVATE_IM, R.string.sound_spoken_readout_channel_private_im, "private_im"),
                Triple(SpokenReadoutChannel.GROUP_CHAT, R.string.sound_spoken_readout_channel_group_chat, "group_chat"),
                Triple(SpokenReadoutChannel.RADAR_ALERTS, R.string.sound_spoken_readout_channel_radar_alerts, "radar_alerts"),
                Triple(SpokenReadoutChannel.SCRIPT_DIALOGS, R.string.sound_spoken_readout_channel_script_dialogs, "script_dialogs"),
            )
            for ((channel, labelRes, tagSuffix) in channels) {
                val selected = cfg.isSpokenReadoutChannelEnabled(channel)
                ThemedChip(
                    selected = selected && cfg.spokenReadoutEnabled,
                    enabled = cfg.spokenReadoutEnabled,
                    onClick = {
                        host.setAudio { it.withSpokenReadoutChannelEnabled(channel, !selected) }
                    },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sound_spoken_readout_channel_$tagSuffix"),
                )
            }
        }
        if (cfg.spokenReadoutEnabled) {
            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                ThemedChip(
                    label = stringResource(R.string.sound_spoken_readout_skip_chip),
                    onClick = { host.spokenReadout.skipCurrent() },
                    enabled = spokenReadoutState.isSpeaking || spokenReadoutState.queueDepth > 0,
                    modifier = Modifier.testTag("sound_spoken_readout_skip"),
                )
                ThemedChip(
                    label = stringResource(
                        if (spokenReadoutState.isMuted) {
                            R.string.sound_spoken_readout_unmute_chip
                        } else {
                            R.string.sound_spoken_readout_mute_chip
                        },
                    ),
                    onClick = {
                        val _ = host.spokenReadout.toggleMuted()
                    },
                    modifier = Modifier.testTag("sound_spoken_readout_mute"),
                )
            }
        }
    }
}
