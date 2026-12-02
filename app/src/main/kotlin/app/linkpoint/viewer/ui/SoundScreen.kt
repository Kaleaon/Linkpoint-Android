package app.linkpoint.viewer.ui

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.model.MediaState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlin.math.roundToInt

/**
 * Full Second Life-grade Audio, Streaming, Media & Local Sounds mixer styled natively for all
 * 6 Linkpoint Layout Packs via [ThemedToolPanel].
 */
@Composable
fun SoundScreen(host: ViewerHost) {
    val cfg by host.audioSettings.collectAsState()
    val playing by host.soundController.playing.collectAsState()
    val activeSources by host.soundController.activeSources.collectAsState()
    val audio by host.parcelAudio.state.collectAsState()
    val parcel by host.session.parcel.collectAsState()
    val playback by host.session.mediaPlayback.collectAsState()
    val ctx = LocalContext.current

    var customUrlDraft by remember(audio.customMusicUrl) { mutableStateOf(audio.customMusicUrl) }
    var videoPlayerUrl by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("sound_mixer_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "voice_sheet") {
                VoiceControlsSheet(host = host)
            }

            item(key = "master_mixer") {
                ThemedToolPanel(
                    title = "Master Audio Mixer",
                    subtitle = if (cfg.masterMuted) "ALL AUDIO MUTED" else "Master ${(cfg.masterVolume * 100).roundToInt()}%",
                    accentColor = if (cfg.masterMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    headerActions = {
                        IconButton(
                            onClick = { host.setAudio { it.copy(masterMuted = !it.masterMuted) } },
                            modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("sound_master_mute"),
                        ) {
                            Icon(
                                imageVector = if (cfg.masterMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (cfg.masterMuted) "Unmute all audio" else "Mute all audio",
                            )
                        }
                    },
                ) {
                    Slider(
                        value = cfg.masterVolume,
                        onValueChange = { v -> host.setAudio { it.copy(masterVolume = v, masterMuted = false) } },
                        enabled = !cfg.masterMuted,
                        modifier = Modifier.testTag("sound_master_slider"),
                    )
                }
            }

            item(key = "parcel_music_stream") {
                val parcelMusic = parcel?.musicUrl?.takeIf { it.isNotBlank() }
                val activeUrl = audio.activeMusicUrl
                val meta = audio.musicMeta
                ThemedToolPanel(
                    title = "Parcel Music & Live Radio",
                    subtitle = buildString {
                        append(statusText(audio.music, audio.musicMessage, cfg.effectiveMusicOn))
                        meta.bitrateKbps?.let { append(" · ${it} kbps") }
                    },
                    accentColor = MaterialTheme.colorScheme.secondary,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = cfg.musicOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(musicOn = on) } },
                            modifier = Modifier.testTag("sound_music_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Music stream (${(cfg.musicVolume * 100).roundToInt()}%)")
                            Text(
                                "Media3 engine · SHOUTcast, Icecast, MP3, AAC+, Ogg, HLS & .pls/.m3u",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (activeUrl != null) {
                            IconButton(
                                onClick = { host.parcelAudio.reconnectMusic() },
                                modifier = Modifier.defaultMinSize(48.dp, 48.dp).testTag("sound_music_reconnect"),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Reconnect stream")
                            }
                        }
                    }
                    Slider(
                        value = cfg.musicVolume,
                        onValueChange = { v -> host.setAudio { it.copy(musicVolume = v) } },
                        enabled = cfg.effectiveMusicOn,
                        modifier = Modifier.testTag("sound_music_slider"),
                    )
                    if (!meta.nowPlaying.isNullOrBlank() || !meta.station.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                meta.nowPlaying?.let {
                                    Text(it, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                meta.station?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Text(
                        text = when {
                            audio.customMusicUrl.isNotBlank() -> "Custom override: ${audio.customMusicUrl}"
                            parcelMusic != null -> "Parcel stream: $parcelMusic"
                            else -> "This parcel has no music stream URL. Enter a custom stream below to listen anytime."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OutlinedTextField(
                        value = customUrlDraft,
                        onValueChange = { customUrlDraft = it },
                        label = { Text("Custom stream URL override (optional)") },
                        placeholder = { Text("https://stream.example.com/listen.pls") },
                        singleLine = true,
                        isError = customUrlDraft.isNotBlank() && !StreamUrlResolver.isPlayableHttpUrl(customUrlDraft),
                        modifier = Modifier.fillMaxWidth().testTag("sound_custom_stream_input"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = customUrlDraft.isNotBlank() && StreamUrlResolver.isPlayableHttpUrl(customUrlDraft),
                            onClick = { host.parcelAudio.setCustomMusicUrl(customUrlDraft) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_custom_stream_play"),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Play Stream")
                        }
                        if (audio.customMusicUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    customUrlDraft = ""
                                    host.parcelAudio.setCustomMusicUrl("")
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_custom_stream_clear"),
                            ) {
                                Text("Use Parcel Stream")
                            }
                        }
                    }
                }
            }

            item(key = "local_3d_sounds") {
                ThemedToolPanel(
                    title = "3D In-World Local Sounds",
                    subtitle = if (cfg.effectiveSoundOn) "$playing active channel(s) · Short & 30s loops" else "Off",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = cfg.soundOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(soundOn = on) } },
                            modifier = Modifier.testTag("sound_3d_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("3D object & ambient sounds (${(cfg.soundVolume * 100).roundToInt()}%)")
                            Text(
                                "Distance rolloff + constant-power stereo panning; hybrid engine plays both short effects and 10–30s ambient loops.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Slider(
                        value = cfg.soundVolume,
                        onValueChange = { v -> host.setAudio { it.copy(soundVolume = v) } },
                        enabled = cfg.effectiveSoundOn,
                        modifier = Modifier.testTag("sound_3d_slider"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = cfg.earsAtCamera,
                            onCheckedChange = { on -> host.setAudio { it.copy(earsAtCamera = on) } },
                            modifier = Modifier.testTag("sound_ears_camera_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Spatialize from Camera (Ears at Camera)")
                            Text(
                                if (cfg.earsAtCamera) "3D panning follows your camera position & look direction"
                                else "3D panning follows your avatar body position & facing",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (activeSources.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Active Nearby Sound Sources", style = MaterialTheme.typography.labelLarge)
                        for (src in activeSources.take(8)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(src.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${"%.1f".format(src.distanceMeters)} m · ${if (src.looping) "looping" else "one-shot"} · ${(src.loudness * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val muteTarget = src.objectId ?: src.ownerId
                                if (muteTarget != null) {
                                    IconButton(
                                        onClick = {
                                            host.session.muteEntity(
                                                id = muteTarget,
                                                name = src.label,
                                                isObject = src.objectId != null,
                                            )
                                        },
                                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                                    ) {
                                        Icon(Icons.Filled.Block, contentDescription = "Mute sound source", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "local_ui_sounds") {
                ThemedToolPanel(
                    title = "Local UI & Feedback Sounds",
                    subtitle = if (cfg.effectiveUiOn) "On (${(cfg.uiSoundsVolume * 100).roundToInt()}%)" else "Off",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = cfg.uiSoundsOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(uiSoundsOn = on) } },
                            modifier = Modifier.testTag("sound_ui_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Viewer UI & alert chimes")
                            Text(
                                "Local chimes for teleports, IMs, alerts, and camera snapshots.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Slider(
                        value = cfg.uiSoundsVolume,
                        onValueChange = { v -> host.setAudio { it.copy(uiSoundsVolume = v) } },
                        enabled = cfg.effectiveUiOn,
                        modifier = Modifier.testTag("sound_ui_slider"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedHudChip(
                            label = "Stereo L→R Test",
                            onClick = { host.uiSounds.play(UiSoundEffect.STEREO_TEST) },
                            modifier = Modifier.testTag("sound_test_stereo"),
                        )
                        ThemedHudChip(
                            label = "IM Chime",
                            onClick = { host.uiSounds.play(UiSoundEffect.IM_RECEIVED) },
                            modifier = Modifier.testTag("sound_test_im"),
                        )
                        ThemedHudChip(
                            label = "Teleport",
                            onClick = { host.uiSounds.play(UiSoundEffect.TELEPORT) },
                            modifier = Modifier.testTag("sound_test_tp"),
                        )
                    }
                }
            }

            item(key = "parcel_media") {
                val media = audio.media
                ThemedToolPanel(
                    title = "Parcel Media (Audio & Video)",
                    subtitle = if (media == null) "None on parcel" else statusText(audio.mediaStatus, audio.mediaMessage, cfg.effectiveMediaOn),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = cfg.mediaOn,
                            onCheckedChange = { on -> host.setAudio { it.copy(mediaOn = on) } },
                            modifier = Modifier.testTag("sound_media_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Parcel media volume (${(cfg.mediaVolume * 100).roundToInt()}%)")
                    }
                    Slider(
                        value = cfg.mediaVolume,
                        onValueChange = { v -> host.setAudio { it.copy(mediaVolume = v) } },
                        enabled = cfg.effectiveMediaOn,
                        modifier = Modifier.testTag("sound_media_slider"),
                    )
                    if (media == null) {
                        Text("This parcel has no media stream.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        if (media.description.isNotBlank()) Text(media.description, style = MaterialTheme.typography.titleSmall)
                        Text(media.url.ifBlank { "(texture only, no URL)" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val kind = when {
                            media.isAudioOnly -> "Audio"
                            media.type.isNotBlank() -> media.type
                            else -> "Video or web page"
                        }
                        val size = if (media.width > 0 && media.height > 0) " · ${media.width}×${media.height}" else ""
                        Text("$kind$size" + if (media.loop) " · loops" else "", style = MaterialTheme.typography.labelSmall)
                        Text(
                            "Region command: " + when (playback.state) {
                                MediaState.PLAYING -> "playing"
                                MediaState.PAUSED -> "paused"
                                MediaState.STOPPED -> "stopped"
                            } + if (playback.timeSeconds > 0f) " at %.0f s".format(playback.timeSeconds) else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (media.isAudioOnly && media.url.isNotBlank()) {
                            Button(
                                onClick = { host.parcelAudio.setUserPlay(!audio.mediaStartedByUser) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_media_toggle_play"),
                            ) {
                                Icon(if (audio.mediaStartedByUser) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(if (audio.mediaStartedByUser) "Stop Media" else "Play Media")
                            }
                        } else if (media.url.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (isLikelyVideoUrl(media.url, media.type)) {
                                    Button(
                                        onClick = { videoPlayerUrl = media.url },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_media_play_video"),
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Watch In-App")
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(media.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        }
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                ) {
                                    Text("Open Externally")
                                }
                            }
                        }
                    }
                }
            }

            item(key = "audio_streaming_cache") {
                val overview by host.cacheOverview.collectAsState()
                val soundStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.SOUNDS }
                val streamStats = overview.buckets.firstOrNull { it.bucket == CacheBucket.STREAMING }
                androidx.compose.runtime.LaunchedEffect(Unit) { host.refreshCacheOverview() }
                ThemedToolPanel(
                    title = "Sound & Streaming Disk Caches",
                    subtitle = "Total budget: ${AssetCacheManager.formatBytes(overview.totalLimitBytes)} (up to 100 GB in Settings)",
                ) {
                    Text(
                        "Local Sounds: ${AssetCacheManager.formatBytes(soundStats?.bytesUsed ?: 0L)} / ${AssetCacheManager.formatBytes(soundStats?.limitBytes ?: 0L)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Streaming Media: ${AssetCacheManager.formatBytes(streamStats?.bytesUsed ?: 0L)} / ${AssetCacheManager.formatBytes(streamStats?.limitBytes ?: 0L)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { host.clearCacheBucket(CacheBucket.SOUNDS) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_clear_sounds_cache"),
                        ) { Text("Clear Sounds") }
                        OutlinedButton(
                            onClick = { host.clearCacheBucket(CacheBucket.STREAMING) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("sound_clear_streaming_cache"),
                        ) { Text("Clear Streams") }
                    }
                }
            }
        }
    }

    videoPlayerUrl?.let { url ->
        ParcelVideoPlayerDialog(host = host, url = url, volume = cfg.effectiveMediaVolume, onDismiss = { videoPlayerUrl = null })
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ParcelVideoPlayerDialog(host: ViewerHost, url: String, volume: Float, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var errorMessage by remember(url) { mutableStateOf<String?>(null) }
    val exo = remember(url) {
        val dsFactory = host.streamingCache.buildMediaDataSourceFactory("Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)")
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dsFactory))
            .build()
            .apply {
                this.volume = volume.coerceIn(0f, 1f)
                addListener(object : Player.Listener {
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
                        errorMessage = if (code != null) {
                            "Video stream unavailable (HTTP $code)"
                        } else {
                            "Video playback error: ${error.errorCodeName}"
                        }
                    }
                })
                setMediaItem(MediaItem.fromUri(Uri.parse(url)))
                playWhenReady = true
                prepare()
            }
    }
    DisposableEffect(exo) {
        onDispose { exo.release() }
    }
    Dialog(onDismissRequest = onDismiss) {
        ThemedToolPanel(
            title = "Parcel Video Stream",
            subtitle = url,
            onClose = onDismiss,
            modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp).testTag("parcel_video_dialog"),
        ) {
            errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        player = exo
                        useController = true
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text("Close Player")
            }
        }
    }
}

private fun isLikelyVideoUrl(url: String, mime: String): Boolean {
    val m = mime.lowercase()
    val u = url.lowercase()
    return m.startsWith("video/") ||
        u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".m3u8") || u.endsWith(".mov") || u.endsWith(".mkv")
}

private fun statusText(s: StreamStatus, message: String?, enabled: Boolean) = when {
    !enabled -> "Off / Muted"
    s == StreamStatus.ERROR -> message ?: "Could not play"
    s == StreamStatus.PREPARING -> message ?: "Connecting…"
    s == StreamStatus.PLAYING -> "Playing"
    s == StreamStatus.PAUSED -> "Paused"
    else -> "Idle"
}
