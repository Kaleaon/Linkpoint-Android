package app.linkpoint.viewer.audio

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.extractor.metadata.icy.IcyHeaders
import androidx.media3.extractor.metadata.icy.IcyInfo
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainPolicy
import app.linkpoint.core.audio.ResolvedStream
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.media.MediaPlayerRole
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.net.BlockedMediaTargetException
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.net.URI
import java.net.UnknownHostException
import java.net.UnknownServiceException

enum class StreamStatus { IDLE, PREPARING, PLAYING, PAUSED, ERROR }

internal data class LocalizedStreamMessage(
    val key: MediaAudioStringKey,
    val formatArgs: List<Any> = emptyList(),
) {
    fun resolve(context: Context): String = if (formatArgs.isEmpty()) {
        MediaAudioHostBridge.getString(context, key)
    } else {
        MediaAudioHostBridge.getString(context, key, *formatArgs.toTypedArray())
    }
}

data class StreamMeta(
    val nowPlaying: String? = null,
    val station: String? = null,
    val resolvedUrl: String? = null,
    val bitrateKbps: Int? = null,
)

/**
 * Metadata to carry into opening [url] as the current candidate.
 *
 * A different candidate URL is a different endpoint (fallback mirror or a
 * reconnect that fell back to the primary), so the previous endpoint's
 * track, station, and bitrate must not keep showing until — or unless —
 * the new endpoint sends its own ICY metadata. The first candidate keeps
 * the probe-discovered station because [StreamMeta.resolvedUrl] already
 * names it. Reopening the same endpoint after an error keeps the station
 * and bitrate but drops the track, which may have changed during the
 * outage.
 */
internal fun StreamMeta.forCandidate(url: String, reopening: Boolean): StreamMeta = when {
    url != resolvedUrl -> StreamMeta(resolvedUrl = url)
    reopening -> copy(nowPlaying = null)
    else -> this
}

/**
 * Applies one ICY `StreamTitle` update. An empty title is an explicit
 * "nothing playing" from the station (track ended, DJ talk break), so it
 * clears [StreamMeta.nowPlaying] instead of leaving the last track up.
 */
internal fun StreamMeta.withIcyTitle(rawTitle: String?): StreamMeta = copy(nowPlaying = rawTitle?.trim()?.takeIf { it.isNotEmpty() })

/**
 * Production Jetpack Media3 / ExoPlayer internet audio stream engine for Second Life parcel music
 * and parcel audio media.
 *
 * Handles:
 *  - SHOUTcast v1/v2 & Icecast live radio (MP3, AAC/AAC+, Ogg Vorbis, Opus)
 *  - `.pls`, `.m3u`, and `.xspf` playlist unpacking via [StreamUrlResolver]
 *  - HLS (`.m3u8`) adaptive streams via [HlsMediaSource]
 *  - HTTP <-> HTTPS cross-protocol redirects (via OkHttp)
 *  - Live ICY metadata (`IcyInfo` / `IcyHeaders`: Now Playing track, station name, bitrate)
 *  - Android AudioFocus & headphone-unplug (`setHandleAudioBecomingNoisy`)
 *  - Automatic fallback URL cycling & live-stream reconnect backoff
 */
@OptIn(UnstableApi::class)
internal class StreamPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mediaPlayerFactory: MediaPlayerFactory,
    private val isPrimaryAudio: Boolean = false,
    private val cacheController: StreamingCacheController? = null,
    private val audioProcessors: List<AudioProcessor> = emptyList(),
    private val onPlayerChanged: (ExoPlayer?) -> Unit = {},
    private val onAudioBecomingNoisy: () -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val domainFilterEvaluator: ((String) -> MediaDomainEvaluation)? = null,
    private val onDomainPromptRequired: ((String) -> Unit)? = null,
    private val okHttpOverride: OkHttpClient? = null,
    private val onNetworkBytesTransferred: (Long) -> Unit = {},
    private val onChange: (StreamStatus, String?, StreamMeta) -> Unit,
) {
    private var player: ExoPlayer? = null

    val activePlayer: ExoPlayer?
        get() = player

    @Volatile
    private var requestedUrl: String? = null
    private var candidates: List<String> = emptyList()
    private var candidateIndex = 0
    private var isHlsStream = false

    @Volatile
    private var wantPlaying = false
    private var wantLoop = false
    private var currentVolume = 0.6f

    @Volatile
    private var permanentFailure = false

    val canReconnect: Boolean
        get() = requestedUrl != null && wantPlaying && !permanentFailure

    /**
     * True when the stream is actively playing/preparing or sitting in a recoverable transient
     * [StreamStatus.ERROR] state after retry exhaustion, so network/Doze recovery coordinators
     * may attempt an automatic reconnect.
     */
    val isRecoverable: Boolean
        get() = canReconnect &&
            (status == StreamStatus.PLAYING || status == StreamStatus.PREPARING || status == StreamStatus.ERROR)

    internal val volume: Float
        get() = currentVolume

    @Volatile
    private var status = StreamStatus.IDLE
    private var meta = StreamMeta()

    @Volatile
    private var lastMessageSpec: LocalizedStreamMessage? = null
    private var resolveJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    private var pendingSeekMs: Long? = null

    internal val okHttp: OkHttpClient = okHttpOverride
        ?: cacheController?.directOkHttpClient
        ?: ParcelMediaHttpGuard.newMediaOkHttpClientBuilder().build()

    private val probeOkHttp: OkHttpClient by lazy {
        if (domainFilterEvaluator != null) {
            okHttp.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        } else {
            okHttp
        }
    }

    private val passiveTransferListener = object : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
            if (isNetwork && bytesTransferred > 0) {
                onNetworkBytesTransferred(bytesTransferred.toLong())
            }
        }
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    }

    private fun currentDataSourceFactory() = cacheController?.buildMediaDataSourceFactory(USER_AGENT, passiveTransferListener)
        ?: OkHttpDataSource.Factory(okHttp)
            .setUserAgent(USER_AGENT)
            .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))
            .setTransferListener(passiveTransferListener)

    fun update(url: String?, play: Boolean, loop: Boolean, volume: Float) {
        val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() }
        wantPlaying = play
        wantLoop = loop
        currentVolume = volume.coerceIn(0f, 1f)

        if (cleanUrl != requestedUrl) {
            stopInternal(clearUrl = true)
            requestedUrl = cleanUrl
            if (cleanUrl != null && play) {
                startResolution(cleanUrl)
            } else if (cleanUrl != null) {
                emit(StreamStatus.PAUSED, null, StreamMeta())
            }
            return
        }

        val p = player
        if (p != null) {
            p.volume = currentVolume
            p.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            p.playWhenReady = play
            if (!play && (status == StreamStatus.PLAYING || status == StreamStatus.PREPARING)) {
                emit(StreamStatus.PAUSED, null, meta)
            }
        } else if (cleanUrl != null && play && resolveJob?.isActive != true) {
            startResolution(cleanUrl)
        } else if (!play && status == StreamStatus.PREPARING) {
            resolveJob?.cancel()
            resolveJob = null
            emit(StreamStatus.PAUSED, null, meta)
        }
    }

    fun setVolume(volume: Float) {
        currentVolume = volume.coerceIn(0f, 1f)
        player?.volume = currentVolume
    }

    /** Force-reconnect the currently active stream (useful after network handoff or DJ switch). */
    fun reconnect() {
        val url = requestedUrl ?: return
        if (!wantPlaying) return
        stopInternal(clearUrl = false)
        startResolution(url)
    }

    fun seekTo(ms: Int) {
        val target = ms.coerceAtLeast(0).toLong()
        val p = player
        if (p != null && p.playbackState != Player.STATE_IDLE) {
            p.seekTo(target)
        } else {
            pendingSeekMs = target
        }
    }

    /**
     * Releases the active [ExoPlayer] instance so the streaming cache can be safely reconfigured
     * without clearing [requestedUrl], [wantPlaying], [wantLoop], or [currentVolume].
     */
    fun releaseForCacheReset() {
        stopInternal(clearUrl = false)
        emit(StreamStatus.IDLE, null, meta)
    }

    /**
     * Releases the local [ExoPlayer] while playback is handed off to a remote `CastPlayer`,
     * stopping local speaker output cleanly without clearing [requestedUrl].
     */
    fun suspendForRemoteCast() {
        wantPlaying = false
        stopInternal(clearUrl = false)
    }

    fun release() {
        stopInternal(clearUrl = true)
    }

    internal fun resolveCurrentMessage(localeContext: Context = context): String? = lastMessageSpec?.resolve(localeContext)

    private fun stopInternal(clearUrl: Boolean) {
        resolveJob?.cancel()
        resolveJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        permanentFailure = false
        pendingSeekMs = null
        lastMessageSpec = null
        val previousPlayer = player
        player = null
        if (previousPlayer != null) {
            onPlayerChanged(null)
            mediaPlayerFactory.unregister(previousPlayer)
            val _ = runCatching { previousPlayer.stop() }
            val _ = runCatching { previousPlayer.release() }
        }
        candidates = emptyList()
        candidateIndex = 0
        meta = StreamMeta()
        if (clearUrl) {
            requestedUrl = null
            emit(StreamStatus.IDLE, null, meta)
        }
    }

    private fun startResolution(rawUrl: String) {
        permanentFailure = false
        if (!StreamUrlResolver.isPlayableHttpUrl(rawUrl)) {
            permanentFailure = true
            emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_UNSUPPORTED_URL, m = StreamMeta())
            return
        }
        when (domainFilterEvaluator?.invoke(rawUrl)) {
            MediaDomainEvaluation.INVALID_HOST -> {
                permanentFailure = true
                emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_NON_PUBLIC, m = StreamMeta())
                return
            }

            MediaDomainEvaluation.BLOCKED -> {
                permanentFailure = true
                val host = MediaDomainPolicy.extractNormalizedHost(rawUrl) ?: rawUrl
                emitLocalized(StreamStatus.IDLE, MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS, host, m = StreamMeta())
                return
            }

            MediaDomainEvaluation.PROMPT_REQUIRED -> {
                permanentFailure = true
                val host = MediaDomainPolicy.extractNormalizedHost(rawUrl) ?: rawUrl
                onDomainPromptRequired?.invoke(rawUrl)
                emitLocalized(StreamStatus.IDLE, MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS, host, m = StreamMeta())
                return
            }

            MediaDomainEvaluation.ALLOWED, null -> Unit
        }
        emitLocalized(StreamStatus.PREPARING, MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING, m = StreamMeta())
        resolveJob?.cancel()
        resolveJob = scope.launch(ioDispatcher) {
            val resolved = resolvePlaylistIfNeeded(rawUrl)
            val allUrls = buildList {
                add(resolved.streamUrl)
                addAll(resolved.fallbackUrls)
            }.distinct()
            val probe = probePlayableCandidates(allUrls, resolved.isHls, resolved.playlistTitle)
            withContext(mainDispatcher) {
                if (requestedUrl != rawUrl) return@withContext
                when (probe) {
                    is ProbeOutcome.Playable -> {
                        candidates = probe.remainingUrls
                        candidateIndex = 0
                        isHlsStream = probe.isHls
                        meta = StreamMeta(
                            station = probe.title ?: resolved.playlistTitle,
                            resolvedUrl = probe.remainingUrls.firstOrNull(),
                        )
                        openCurrentCandidate()
                    }

                    is ProbeOutcome.DomainBlocked -> {
                        permanentFailure = true
                        candidates = emptyList()
                        candidateIndex = 0
                        emitLocalized(
                            StreamStatus.IDLE,
                            MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS,
                            probe.domain,
                            m = StreamMeta(),
                        )
                    }

                    is ProbeOutcome.DomainPromptRequired -> {
                        permanentFailure = true
                        candidates = emptyList()
                        candidateIndex = 0
                        emitLocalized(
                            StreamStatus.IDLE,
                            MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS,
                            probe.domain,
                            m = StreamMeta(),
                        )
                    }

                    is ProbeOutcome.Failed -> {
                        permanentFailure = probe.isPermanent
                        candidates = emptyList()
                        candidateIndex = 0
                        val failedMeta = StreamMeta(resolvedUrl = rawUrl)
                        if (probe.messageSpec != null) {
                            emitLocalized(StreamStatus.ERROR, probe.messageSpec, failedMeta)
                        } else {
                            lastMessageSpec = null
                            emit(StreamStatus.ERROR, probe.message, failedMeta)
                        }
                    }
                }
            }
        }
    }

    internal sealed class ProbeOutcome {
        data class Playable(
            val remainingUrls: List<String>,
            val isHls: Boolean,
            val title: String?,
        ) : ProbeOutcome()

        data class DomainBlocked(val domain: String) : ProbeOutcome()

        data class DomainPromptRequired(val domain: String) : ProbeOutcome()

        data class Failed(
            val message: String,
            val messageSpec: LocalizedStreamMessage? = null,
            val isPermanent: Boolean = false,
        ) : ProbeOutcome()
    }

    /**
     * Probe stream candidates via OkHttp before handing a URL to ExoPlayer so dead endpoints
     * (HTTP 404/410/403), HTML status pages on SHOUTcast root paths, or disguised playlist URLs
     * are handled cleanly without spamming `ExoPlayerImplInternal` `InvalidResponseCodeException`s.
     */
    internal fun probePlayableCandidates(
        initialUrls: List<String>,
        initialIsHls: Boolean,
        initialTitle: String?,
    ): ProbeOutcome {
        val queue = ArrayDeque(initialUrls)
        val visited = HashSet<String>()
        var lastHttpFailure: Int? = null
        var sawBlockedTarget = false
        var sawCleartextBlocked = false
        var domainBlockedHost: String? = null
        var redirectHops = 0
        var discoveredTitle = initialTitle

        while (queue.isNotEmpty()) {
            val url = queue.removeFirst()
            if (!visited.add(url)) continue
            if (!StreamUrlResolver.isPlayableHttpUrl(url)) {
                sawBlockedTarget = true
                Log.w(TAG, "Blocked non-public stream candidate: $url")
                continue
            }
            when (domainFilterEvaluator?.invoke(url)) {
                MediaDomainEvaluation.INVALID_HOST -> {
                    sawBlockedTarget = true
                    Log.w(TAG, "Blocked invalid stream candidate: $url")
                    continue
                }

                MediaDomainEvaluation.BLOCKED -> {
                    domainBlockedHost = MediaDomainPolicy.extractNormalizedHost(url) ?: url
                    Log.i(TAG, "Media filter blocked stream candidate host: $domainBlockedHost")
                    continue
                }

                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                    val host = MediaDomainPolicy.extractNormalizedHost(url) ?: url
                    onDomainPromptRequired?.invoke(url)
                    return ProbeOutcome.DomainPromptRequired(host)
                }

                MediaDomainEvaluation.ALLOWED, null -> Unit
            }

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Icy-MetaData", "1")
                .build()

            val outcome = runCatching {
                probeOkHttp.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val finalUrl = resp.request.url.toString()
                    val ct = resp.header("Content-Type")
                    val icyName = resp.header("icy-name")?.trim()?.takeIf { it.isNotEmpty() }
                    if (icyName != null && discoveredTitle == null) {
                        discoveredTitle = icyName
                    }

                    if (resp.isRedirect) {
                        val location = resp.header("Location")
                        val resolved = location?.let { resp.request.url.resolve(it) }
                        if (resolved == null ||
                            !ParcelMediaHttpGuard.isAllowedParcelMediaRedirect(resp.request.url.scheme, resolved.toString())
                        ) {
                            sawBlockedTarget = true
                            Log.w(TAG, "Blocked redirect to non-public stream target from $url")
                            null
                        } else {
                            val redirectUrl = resolved.toString()
                            when (domainFilterEvaluator?.invoke(redirectUrl)) {
                                MediaDomainEvaluation.INVALID_HOST -> {
                                    sawBlockedTarget = true
                                    null
                                }

                                MediaDomainEvaluation.BLOCKED -> {
                                    domainBlockedHost = MediaDomainPolicy.extractNormalizedHost(redirectUrl) ?: redirectUrl
                                    Log.i(TAG, "Media filter blocked stream redirect host: $domainBlockedHost")
                                    null
                                }

                                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                                    val host = MediaDomainPolicy.extractNormalizedHost(redirectUrl) ?: redirectUrl
                                    onDomainPromptRequired?.invoke(redirectUrl)
                                    ProbeOutcome.DomainPromptRequired(host)
                                }

                                MediaDomainEvaluation.ALLOWED, null -> {
                                    if (redirectHops < MAX_REDIRECT_HOPS && redirectUrl !in visited) {
                                        redirectHops++
                                        queue.addFirst(redirectUrl)
                                    } else {
                                        lastHttpFailure = code
                                    }
                                    null
                                }
                            }
                        }
                    } else if (!resp.isSuccessful) {
                        lastHttpFailure = code
                        Log.w(TAG, "Stream preflight HTTP $code for $url")
                        null
                    } else if (StreamUrlResolver.looksLikePlaylistUrl(finalUrl) ||
                        StreamUrlResolver.looksLikePlaylistContentType(ct)
                    ) {
                        val body = readBoundedPlaylistText(resp.body)
                        val parsed = StreamUrlResolver.parsePlaylistBody(body, finalUrl, ct)
                        if (parsed != null) {
                            if (parsed.isHls) {
                                ProbeOutcome.Playable(
                                    remainingUrls = listOf(parsed.streamUrl) + parsed.fallbackUrls,
                                    isHls = true,
                                    title = parsed.playlistTitle ?: discoveredTitle,
                                )
                            } else {
                                if (parsed.playlistTitle != null && discoveredTitle == null) {
                                    discoveredTitle = parsed.playlistTitle
                                }
                                // Queue extracted entries at the front of the queue to probe them next.
                                val entries = listOf(parsed.streamUrl) + parsed.fallbackUrls
                                for (entry in entries.asReversed()) {
                                    if (entry !in visited) queue.addFirst(entry)
                                }
                                null
                            }
                        } else {
                            ProbeOutcome.Playable(
                                remainingUrls = listOf(finalUrl) + queue.toList(),
                                isHls = initialIsHls || StreamUrlResolver.isHlsUrl(finalUrl),
                                title = discoveredTitle,
                            )
                        }
                    } else if (StreamUrlResolver.isHtmlContentType(ct) && queue.isNotEmpty()) {
                        // Bare SHOUTcast v1 `/` often returns an HTML status page; skip to `/;` fallback.
                        null
                    } else {
                        ProbeOutcome.Playable(
                            remainingUrls = listOf(finalUrl) + queue.toList(),
                            isHls = initialIsHls || StreamUrlResolver.isHlsUrl(finalUrl),
                            title = discoveredTitle,
                        )
                    }
                }
            }.getOrElse { e ->
                Log.w(TAG, "Stream preflight error for $url: ${e.message}")
                val blocked = e is BlockedMediaTargetException ||
                    (e is UnknownHostException && e.message?.startsWith("Blocked non-public media") == true)
                when {
                    blocked -> {
                        sawBlockedTarget = true
                        null
                    }

                    isCleartextBlocked(e) -> {
                        sawCleartextBlocked = true
                        val httpsCandidate = upgradeToHttpsIfHttp(url)
                        if (httpsCandidate != null && httpsCandidate !in visited) {
                            queue.addFirst(httpsCandidate)
                        }
                        null
                    }

                    queue.isEmpty() && lastHttpFailure == null && !sawBlockedTarget && !sawCleartextBlocked && domainBlockedHost == null -> {
                        // Transient IO errors may still succeed via ExoPlayer or next candidate.
                        ProbeOutcome.Playable(listOf(url), initialIsHls || StreamUrlResolver.isHlsUrl(url), discoveredTitle)
                    }

                    else -> null
                }
            }

            if (outcome != null) return outcome
        }

        if (domainBlockedHost != null && lastHttpFailure == null && !sawBlockedTarget) {
            return ProbeOutcome.DomainBlocked(domainBlockedHost)
        }

        val (errSpec, isPermanent) = when (val code = lastHttpFailure) {
            404, 410 -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_OFFLINE_HTTP, listOf(code)) to true

            401, 403 -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_ACCESS_DENIED_HTTP, listOf(code)) to true

            null -> when {
                sawBlockedTarget -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_NON_PUBLIC) to true
                sawCleartextBlocked -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_POLICY) to true
                else -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_NO_PLAYABLE_URL) to true
            }

            else -> LocalizedStreamMessage(MediaAudioStringKey.WORLD_SOUND_STREAM_UNAVAILABLE_HTTP, listOf(code)) to
                StreamUrlResolver.isPermanentHttpFailure(code)
        }
        return ProbeOutcome.Failed(errSpec.resolve(context), errSpec, isPermanent = isPermanent)
    }

    private fun resolvePlaylistIfNeeded(rawUrl: String): ResolvedStream {
        // HLS manifests are handled directly by Media3 HlsMediaSource.
        if (StreamUrlResolver.isHlsUrl(rawUrl) && !rawUrl.lowercase().contains("listen")) {
            return ResolvedStream(streamUrl = rawUrl, isHls = true)
        }
        // Only pre-fetch body if the URL looks like a playlist (.pls / .m3u / .xspf) so we don't stall live audio streams.
        if (StreamUrlResolver.looksLikePlaylistUrl(rawUrl)) {
            val playlistCandidates = listOfNotNull(rawUrl, upgradeToHttpsIfHttp(rawUrl)).distinct()
            for (playlistUrl in playlistCandidates) {
                val filterEval = domainFilterEvaluator?.invoke(playlistUrl)
                if (filterEval != null && filterEval != MediaDomainEvaluation.ALLOWED) {
                    continue
                }
                var cleartextRejected = false
                val bodyAndType = runCatching {
                    val req = Request.Builder()
                        .url(playlistUrl)
                        .header("User-Agent", USER_AGENT)
                        .build()
                    val playlistHttp = if (domainFilterEvaluator != null) {
                        probeOkHttp
                    } else {
                        cacheController?.cachingOkHttpClient ?: okHttp
                    }
                    playlistHttp.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val ct = resp.header("Content-Type")
                        val text = readBoundedPlaylistText(resp.body)
                        text to ct
                    }
                }.onFailure { err ->
                    cleartextRejected = isCleartextBlocked(err)
                }.getOrNull()
                if (bodyAndType != null) {
                    val parsed = StreamUrlResolver.parsePlaylistBody(bodyAndType.first, playlistUrl, bodyAndType.second)
                    if (parsed != null) return parsed
                }
                if (!cleartextRejected) break
            }
        }
        return StreamUrlResolver.buildCandidates(rawUrl)
    }

    private fun openCurrentCandidate() {
        val url = candidates.getOrNull(candidateIndex) ?: run {
            permanentFailure = true
            emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_NO_PLAYABLE_URL, m = meta)
            return
        }
        val previousPlayer = player
        meta = meta.forCandidate(url, reopening = previousPlayer != null)
        emit(StreamStatus.PREPARING, null, meta)

        player = null
        if (previousPlayer != null) {
            onPlayerChanged(null)
            mediaPlayerFactory.unregister(previousPlayer)
            val _ = runCatching { previousPlayer.release() }
        }
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val dsFactory = currentDataSourceFactory()
        val exo = mediaPlayerFactory.createPlayer(
            context = context,
            role = MediaPlayerRole.AUDIO_STREAM,
            dataSourceFactory = dsFactory,
            isPrimaryAudio = isPrimaryAudio,
            audioProcessors = audioProcessors,
        ) { builder ->
            val _ = builder
                .setAudioAttributes(audioAttrs, false) // AudioFocus coordinated by AppAudioFocusCoordinator
                .setHandleAudioBecomingNoisy(true) // pause when headphones unplug
        }

        exo.volume = currentVolume
        exo.repeatMode = if (wantLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> emit(StreamStatus.PREPARING, null, meta)

                    Player.STATE_READY -> {
                        reconnectAttempt = 0
                        permanentFailure = false
                        pendingSeekMs?.let { pos ->
                            pendingSeekMs = null
                            exo.seekTo(pos)
                        }
                        emit(if (exo.playWhenReady) StreamStatus.PLAYING else StreamStatus.PAUSED, null, meta)
                    }

                    Player.STATE_ENDED -> {
                        if (!wantLoop) emit(StreamStatus.PAUSED, null, meta)
                    }

                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    wantPlaying = false
                    reconnectJob?.cancel()
                    reconnectJob = null
                    emit(StreamStatus.PAUSED, null, meta)
                    onAudioBecomingNoisy()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    reconnectAttempt = 0
                    permanentFailure = false
                    emit(StreamStatus.PLAYING, null, meta)
                } else if (exo.playbackState == Player.STATE_READY) {
                    emit(StreamStatus.PAUSED, null, meta)
                }
            }

            override fun onMetadata(metadata: Metadata) {
                var next = meta
                for (i in 0 until metadata.length()) {
                    when (val entry = metadata.get(i)) {
                        is IcyInfo -> next = next.withIcyTitle(entry.title)

                        is IcyHeaders -> {
                            val name = entry.name?.trim()?.takeIf { it.isNotEmpty() }
                            val kbps = if (entry.bitrate > 0) entry.bitrate / 1000 else null
                            next = next.copy(
                                station = name ?: next.station,
                                bitrateKbps = kbps ?: next.bitrateKbps,
                            )
                        }
                    }
                }
                if (next != meta) {
                    meta = next
                    emit(status, null, meta)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val title = mediaMetadata.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val station = mediaMetadata.station?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val next = meta.copy(
                    nowPlaying = title ?: meta.nowPlaying,
                    station = station ?: meta.station,
                )
                if (next != meta) {
                    meta = next
                    emit(status, null, meta)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlayerError(url, error)
            }
        })

        val mediaItem = MediaItem.fromUri(url.toUri())
        if (isHlsStream || StreamUrlResolver.isHlsUrl(url)) {
            val hlsSource = HlsMediaSource.Factory(dsFactory).createMediaSource(mediaItem)
            exo.setMediaSource(hlsSource)
        } else {
            exo.setMediaItem(mediaItem)
        }
        exo.playWhenReady = wantPlaying
        exo.prepare()
        player = exo
        onPlayerChanged(exo)
    }

    internal fun handlePlayerError(url: String, error: PlaybackException) {
        val httpCode = findHttpResponseCode(error)
        Log.w(TAG, "Media3 stream error (${error.errorCodeName}, http=$httpCode) for $url: ${error.message}")
        // 1. Try next fallback URL (e.g. SHOUTcast `/;` or backup playlist mirror).
        if (candidateIndex + 1 < candidates.size) {
            candidateIndex++
            openCurrentCandidate()
            return
        }
        // 2. Never retry permanent policy or HTTP errors (cleartext blocked, 404/410/403).
        if (isCleartextBlocked(error)) {
            permanentFailure = true
            emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_POLICY, m = meta)
            return
        }
        if (httpCode != null && StreamUrlResolver.isPermanentHttpFailure(httpCode)) {
            permanentFailure = true
            emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_OFFLINE_HTTP, httpCode, m = meta)
            return
        }
        // 3. Retry transient network drops with exponential backoff.
        if (wantPlaying && reconnectAttempt < MAX_RECONNECT_ATTEMPTS) {
            reconnectAttempt++
            val backoffMs = 1_500L * reconnectAttempt
            emitLocalized(
                StreamStatus.PREPARING,
                MediaAudioStringKey.WORLD_SOUND_STREAM_RECONNECTING,
                reconnectAttempt,
                MAX_RECONNECT_ATTEMPTS,
                m = meta,
            )
            reconnectJob?.cancel()
            reconnectJob = scope.launch(mainDispatcher) {
                delay(backoffMs)
                if (wantPlaying && requestedUrl != null) {
                    candidateIndex = 0
                    openCurrentCandidate()
                }
            }
            return
        }
        permanentFailure = false
        val detail = if (httpCode != null) "HTTP $httpCode" else error.errorCodeName
        emitLocalized(StreamStatus.ERROR, MediaAudioStringKey.WORLD_SOUND_STREAM_ERROR_DETAIL, detail, m = meta)
    }

    private fun findHttpResponseCode(error: Throwable?): Int? {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur is HttpDataSource.InvalidResponseCodeException) {
                return cur.responseCode
            }
            cur = cur.cause
            depth++
        }
        return null
    }

    private fun isCleartextBlocked(error: Throwable?): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur is UnknownServiceException) {
                val msg = cur.message.orEmpty()
                if (msg.contains("CLEARTEXT", ignoreCase = true) ||
                    msg.contains("network security policy", ignoreCase = true)
                ) {
                    return true
                }
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun upgradeToHttpsIfHttp(url: String): String? = runCatching {
        val uri = URI(url.trim())
        if (!uri.scheme.equals("http", ignoreCase = true)) return@runCatching null
        val port = if (uri.port == 80) -1 else uri.port
        val upgraded = URI(
            "https",
            uri.userInfo,
            uri.host,
            port,
            uri.path,
            uri.query,
            uri.fragment,
        ).toString()
        if (StreamUrlResolver.isPlayableHttpUrl(upgraded)) upgraded else null
    }.getOrNull()

    private fun readBoundedPlaylistText(body: ResponseBody, maxBytes: Long = MAX_PLAYLIST_BYTES): String {
        val src = body.source()
        src.request(maxBytes)
        return src.buffer.clone().readUtf8(minOf(src.buffer.size, maxBytes))
    }

    private fun emitLocalized(
        s: StreamStatus,
        spec: LocalizedStreamMessage,
        m: StreamMeta = meta,
    ) {
        lastMessageSpec = spec
        status = s
        onChange(s, spec.resolve(context), m)
    }

    private fun emitLocalized(
        s: StreamStatus,
        key: MediaAudioStringKey,
        vararg formatArgs: Any,
        m: StreamMeta = meta,
    ) {
        emitLocalized(s, LocalizedStreamMessage(key, formatArgs.toList()), m)
    }

    private fun emit(s: StreamStatus, message: String?, m: StreamMeta) {
        if (message == null) {
            lastMessageSpec = null
        }
        status = s
        onChange(s, message, m)
    }

    private companion object {
        const val TAG = "StreamPlayer"
        const val USER_AGENT = "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)"
        const val MAX_RECONNECT_ATTEMPTS = 3
        const val MAX_REDIRECT_HOPS = 8
        const val MAX_PLAYLIST_BYTES = 64L * 1024L
    }
}
