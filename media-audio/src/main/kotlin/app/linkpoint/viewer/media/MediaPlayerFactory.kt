package app.linkpoint.viewer.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.MemoryBudgetProfile
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized Media3 [ExoPlayer] factory owned by `ViewerHost`.
 *
 * Every `ExoPlayer` creation site delegates here so buffer durations, byte ceilings, adaptive video
 * track caps, audio-only video-track disabling, and [ActiveExoPlayerRegistry] memory-trim hooks
 * are enforced consistently across all hardware tiers.
 */
@OptIn(UnstableApi::class)
class MediaPlayerFactory constructor(
    private val deviceTierProvider: () -> DeviceTier,
    private val memoryBudgetProvider: () -> MemoryBudgetProfile,
    internal val registry: ActiveExoPlayerRegistry,
) {
    fun currentBudget(role: MediaPlayerRole): MediaPlayerBudget = MediaPlayerBudgetPolicy.resolve(
        deviceTier = deviceTierProvider(),
        memoryBudgetProfile = memoryBudgetProvider(),
        role = role,
    )

    fun createPlayer(
        context: Context,
        role: MediaPlayerRole,
        dataSourceFactory: DataSource.Factory,
        audioAttributes: AudioAttributes? = null,
        handleAudioFocus: Boolean = false,
        handleAudioBecomingNoisy: Boolean = false,
        isPrimaryAudio: Boolean = false,
        audioProcessors: List<AudioProcessor> = emptyList(),
        configureBuilder: (ExoPlayer.Builder) -> Unit = {},
    ): ExoPlayer {
        val budget = currentBudget(role)
        val loadControl = buildLoadControl(budget)
        val trackSelector = buildTrackSelector(context, budget)

        val effectiveAudioAttributes =
            audioAttributes ?: if (role == MediaPlayerRole.VIDEO_OVERLAY) DEFAULT_VIDEO_OVERLAY_AUDIO_ATTRIBUTES else null
        val effectiveHandleAudioFocus =
            if (role == MediaPlayerRole.VIDEO_OVERLAY) false else handleAudioFocus
        val effectiveHandleAudioBecomingNoisy =
            handleAudioBecomingNoisy || role == MediaPlayerRole.VIDEO_OVERLAY

        val builder = if (role == MediaPlayerRole.AUDIO_STREAM && audioProcessors.isNotEmpty()) {
            val processorsArray = audioProcessors.toTypedArray()
            val renderersFactory = object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(processorsArray)
                    .build()
            }
            ExoPlayer.Builder(context, renderersFactory)
        } else {
            ExoPlayer.Builder(context)
        }
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setTrackSelector(trackSelector)
        if (effectiveAudioAttributes != null) {
            val _ = builder.setAudioAttributes(effectiveAudioAttributes, effectiveHandleAudioFocus)
        }
        if (effectiveHandleAudioBecomingNoisy) {
            val _ = builder.setHandleAudioBecomingNoisy(true)
        }
        configureBuilder(builder)

        val player = builder.build()
        registry.register(
            ExoPlayerManagedAdapter(
                playerRef = WeakReference(player),
                trackSelectorRef = WeakReference(trackSelector),
                role = role,
                isPrimaryAudio = isPrimaryAudio,
            ),
        )
        return player
    }

    fun unregister(player: ExoPlayer) {
        registry.unregisterPlayer(player)
    }

    /**
     * Atomically unregisters [player] if it is still active in [ActiveExoPlayerRegistry].
     * Returns `true` when the caller should stop/clear/release [player], or `false` if it was
     * already released and unregistered by a cache-reset teardown.
     */
    fun unregisterIfActive(player: ExoPlayer): Boolean = registry.consumeRegisteredPlayer(player)

    /**
     * Unregisters and releases [player] idempotently on [ExoPlayer.getApplicationLooper].
     * Safe to invoke from Compose `DisposableEffect` or off-looper callers even if
     * [ActiveExoPlayerRegistry.releaseVideoOverlaysForCacheReset] has already stopped, cleared,
     * and released the same player during a cache reset.
     */
    fun releasePlayer(player: ExoPlayer) {
        if (unregisterIfActive(player)) {
            val releaseAction = Runnable {
                val _ = runCatching { player.stop() }
                val _ = runCatching { player.clearMediaItems() }
                val _ = runCatching { player.release() }
            }
            val looper = player.applicationLooper
            if (Looper.myLooper() == looper) {
                releaseAction.run()
            } else {
                val _ = Handler(looper).post(releaseAction)
            }
        }
    }

    internal fun buildLoadControl(budget: MediaPlayerBudget): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            budget.minBufferMs,
            budget.maxBufferMs,
            budget.bufferForPlaybackMs,
            budget.bufferForPlaybackAfterRebufferMs,
        )
        .setTargetBufferBytes(budget.targetBufferBytes)
        .setPrioritizeTimeOverSizeThresholds(budget.prioritizeTimeOverSizeThresholds)
        .setBackBuffer(budget.backBufferDurationMs, budget.retainBackBufferFromKeyframe)
        .build()

    internal fun buildTrackSelector(
        context: Context,
        budget: MediaPlayerBudget,
    ): DefaultTrackSelector = DefaultTrackSelector(context).apply {
        applyBudgetParameters(this, budget)
    }

    internal companion object {
        val DEFAULT_VIDEO_OVERLAY_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        fun applyBudgetParameters(
            trackSelector: DefaultTrackSelector,
            budget: MediaPlayerBudget,
        ) {
            val paramsBuilder = trackSelector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, budget.disableVideoTrack)
            val caps = budget.videoTrackCaps
            if (!budget.disableVideoTrack && caps != null) {
                applyVideoCapsToBuilder(paramsBuilder, caps)
            }
            trackSelector.setParameters(paramsBuilder)
        }

        fun applyVideoTrackCaps(
            trackSelector: DefaultTrackSelector,
            caps: VideoTrackCaps,
        ) {
            val paramsBuilder = trackSelector.buildUponParameters()
            applyVideoCapsToBuilder(paramsBuilder, caps)
            trackSelector.setParameters(paramsBuilder)
        }

        private fun applyVideoCapsToBuilder(
            paramsBuilder: DefaultTrackSelector.Parameters.Builder,
            caps: VideoTrackCaps,
        ) {
            val width = caps.maxWidth
            val height = caps.maxHeight
            if (width != null && height != null) {
                val _ = paramsBuilder.setMaxVideoSize(width, height)
            } else {
                val _ = paramsBuilder.clearVideoSizeConstraints()
            }
            val fps = caps.maxFrameRate
            val _ = paramsBuilder.setMaxVideoFrameRate(fps ?: Int.MAX_VALUE)
            val bitrate = caps.maxBitrate
            val _ = paramsBuilder.setMaxVideoBitrate(bitrate ?: Int.MAX_VALUE)
        }
    }

    private class ExoPlayerManagedAdapter(
        private val playerRef: WeakReference<ExoPlayer>,
        private val trackSelectorRef: WeakReference<DefaultTrackSelector>,
        override val role: MediaPlayerRole,
        override val isPrimaryAudio: Boolean,
    ) : ManagedExoPlayer {
        private val released = AtomicBoolean(false)

        override val isAlive: Boolean
            get() = !released.get() && playerRef.get() != null

        override val isPlaying: Boolean
            get() {
                if (released.get()) return false
                val p = playerRef.get() ?: return false
                return p.isPlaying || p.playWhenReady
            }

        override fun applyVideoTrackCaps(caps: VideoTrackCaps) {
            if (released.get()) return
            val selector = trackSelectorRef.get() ?: return
            applyVideoTrackCaps(selector, caps)
        }

        override fun pauseAndClearBuffers() {
            if (released.get()) return
            val p = playerRef.get() ?: return
            p.pause()
            p.stop()
        }

        override fun stopPlayback() {
            if (released.get()) return
            val p = playerRef.get() ?: return
            p.stop()
        }

        override fun releaseForCacheReset() {
            if (!released.compareAndSet(false, true)) return
            val p = playerRef.get()
            playerRef.clear()
            trackSelectorRef.clear()
            if (p != null) {
                val _ = runCatching { p.stop() }
                val _ = runCatching { p.clearMediaItems() }
                val _ = runCatching { p.release() }
            }
        }

        override fun matchesPlayer(player: Any): Boolean = !released.get() && playerRef.get() === player
    }
}
