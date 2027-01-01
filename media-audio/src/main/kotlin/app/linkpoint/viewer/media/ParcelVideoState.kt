package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Playback lifecycle status for in-world Media3 parcel video. */
enum class ParcelVideoStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    BLOCKED,
    ERROR,
}

/**
 * Immutable snapshot of in-world parcel video playback exposed to `ParcelAudioBar`,
 * `SoundScreen`, and `WorldRendererPickEffects`.
 */
data class ParcelVideoPlaybackState(
    val mediaId: UUID? = null,
    val url: String = "",
    val title: String = "",
    val status: ParcelVideoStatus = ParcelVideoStatus.IDLE,
    val isMuted: Boolean = false,
    val isLooping: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val errorMessage: String? = null,
) {
    /** True when the current parcel defines a video stream bound to a non-null `ParcelMedia.mediaId`. */
    val hasVideoTarget: Boolean
        get() = mediaId != null && url.isNotBlank()

    /** True when in-world playback is actively buffering, playing, or paused. */
    val isActive: Boolean
        get() = status == ParcelVideoStatus.PLAYING ||
            status == ParcelVideoStatus.BUFFERING ||
            status == ParcelVideoStatus.PAUSED

    /** True when playback is currently running or buffering frames. */
    val isPlayingOrBuffering: Boolean
        get() = status == ParcelVideoStatus.PLAYING || status == ParcelVideoStatus.BUFFERING
}

/** Delegate implemented by the headless parcel video controller in `:app`. */
interface ParcelVideoControlActions {
    fun togglePlayPause(): Boolean
    fun play(): Boolean
    fun pause()
    fun stop()
    fun setMuted(muted: Boolean)
    fun toggleMute()
}

/**
 * Host-scoped state and control bridge for in-world parcel video playback.
 *
 * Lives in `:media-audio` and is owned by `ViewerHostAudioVoiceDomain` so UI surfaces in
 * `:viewer-host-ui` (`ParcelAudioBar`) and `:app` (`SoundScreen`, `WorldRendererPickEffects`,
 * `RootDestinationRouting`) can observe state and dispatch actions without circular dependencies.
 */
class ParcelVideoBridgeStore {
    private val _state = MutableStateFlow(ParcelVideoPlaybackState())
    val state: StateFlow<ParcelVideoPlaybackState> = _state.asStateFlow()

    private val _popOutVideoUrl = MutableStateFlow<String?>(null)
    val popOutVideoUrl: StateFlow<String?> = _popOutVideoUrl.asStateFlow()

    @Volatile
    private var controller: ParcelVideoControlActions? = null

    fun attachController(actions: ParcelVideoControlActions) {
        controller = actions
    }

    fun detachController(actions: ParcelVideoControlActions) {
        if (controller === actions) {
            controller = null
        }
    }

    fun updateState(next: ParcelVideoPlaybackState) {
        _state.value = next
    }

    fun togglePlayPause(): Boolean = controller?.togglePlayPause() ?: false

    fun play(): Boolean = controller?.play() ?: false

    fun pause() {
        controller?.pause()
    }

    fun stop() {
        controller?.stop()
    }

    fun setMuted(muted: Boolean) {
        val active = controller
        if (active != null) {
            active.setMuted(muted)
        } else {
            _state.update { it.copy(isMuted = muted) }
        }
    }

    fun toggleMute() {
        val active = controller
        if (active != null) {
            active.toggleMute()
        } else {
            _state.update { it.copy(isMuted = !it.isMuted) }
        }
    }

    /**
     * Request opening the 2D `ParcelVideoPlayerDialog` pop-out for the current parcel video URL
     * (pausing in-world playback so audio does not double-play).
     */
    fun requestPopOut(overrideUrl: String? = null): Boolean {
        val targetUrl = (overrideUrl ?: _state.value.url).trim()
        if (targetUrl.isEmpty()) return false
        controller?.pause()
        _popOutVideoUrl.value = targetUrl
        return true
    }

    fun dismissPopOut() {
        _popOutVideoUrl.value = null
    }
}

/** Pure helpers for parcel video eligibility, texture dimensions, and frame readback cadence. */
object ParcelVideoPolicy {
    /** Default target capture dimensions when neither parcel metadata nor decoder reports a size. */
    const val DEFAULT_VIDEO_WIDTH = 640
    const val DEFAULT_VIDEO_HEIGHT = 360

    /** Minimum frame readback interval (~30 fps cap). */
    const val MIN_FRAME_INTERVAL_MS = 33L

    /** Default balanced frame readback interval (~20 fps). */
    const val BALANCED_FRAME_INTERVAL_MS = 50L

    /** Constrained tier frame readback interval (~15 fps). */
    const val CONSTRAINED_FRAME_INTERVAL_MS = 66L

    /** True when [url] or [mime] identifies a playable video stream (and not an audio-only stream). */
    fun isLikelyParcelVideoUrl(
        url: String,
        mime: String,
    ): Boolean {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return false
        val m = mime.trim().lowercase(Locale.ROOT)
        if (m.startsWith("audio/")) return false
        val pathOnly = trimmedUrl.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (AUDIO_ONLY_EXTENSIONS.any { pathOnly.endsWith(it) }) return false
        return m.startsWith("video/") ||
            VIDEO_EXTENSIONS.any { pathOnly.endsWith(it) }
    }

    /**
     * True when [media] can be rendered in-world onto matching 3D prim faces:
     * non-null `mediaId`, non-blank URL, not audio-only, and recognized as a video stream.
     */
    fun isEligibleInWorldParcelVideo(media: ParcelMedia?): Boolean {
        if (media == null) return false
        val id = media.mediaId ?: return false
        if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) return false
        if (media.isAudioOnly) return false
        return isLikelyParcelVideoUrl(media.url, media.type)
    }

    /**
     * Resolve clamped RGBA8 readback dimensions respecting [ParcelMedia.autoScale],
     * [ParcelMedia.width], [ParcelMedia.height], decoder natural dimensions, and [maxMediaDimension].
     *
     * Never exceeds `maxMediaDimension.coerceIn(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE)`.
     */
    fun resolveCaptureDimensions(
        parcelMedia: ParcelMedia,
        naturalWidth: Int,
        naturalHeight: Int,
        maxMediaDimension: Int,
    ): Pair<Int, Int> {
        val cap = maxMediaDimension.coerceIn(2, ObjectMediaPlayback.MAX_TEXTURE_SIZE)
        val rawW: Int
        val rawH: Int
        when {
            parcelMedia.width > 0 && parcelMedia.height > 0 -> {
                rawW = parcelMedia.width
                rawH = parcelMedia.height
            }

            naturalWidth > 0 && naturalHeight > 0 -> {
                rawW = naturalWidth
                rawH = naturalHeight
            }

            else -> {
                rawW = DEFAULT_VIDEO_WIDTH
                rawH = DEFAULT_VIDEO_HEIGHT
            }
        }
        val (clampedW, clampedH) = if (parcelMedia.autoScale || (parcelMedia.width <= 0 || parcelMedia.height <= 0)) {
            val maxSide = maxOf(rawW, rawH)
            if (maxSide > cap) {
                val scale = cap.toFloat() / maxSide.toFloat()
                val scaledW = (rawW * scale).roundToInt().coerceIn(2, cap)
                val scaledH = (rawH * scale).roundToInt().coerceIn(2, cap)
                scaledW to scaledH
            } else {
                rawW.coerceIn(2, cap) to rawH.coerceIn(2, cap)
            }
        } else {
            rawW.coerceIn(2, cap) to rawH.coerceIn(2, cap)
        }
        return alignEven(clampedW, cap) to alignEven(clampedH, cap)
    }

    /** Resolve throttled frame capture interval in `[33ms, 66ms]` (15–30 fps) for [deviceTier]. */
    fun resolveFrameIntervalMs(deviceTier: DeviceTier): Long = when (deviceTier) {
        DeviceTier.HIGH_END -> MIN_FRAME_INTERVAL_MS
        DeviceTier.STANDARD -> BALANCED_FRAME_INTERVAL_MS
        DeviceTier.CONSTRAINED -> CONSTRAINED_FRAME_INTERVAL_MS
    }

    /** Derive a user-facing title from `ParcelVideoPlaybackState.title`, URL host, or [fallbackLabel]. */
    fun resolveDisplayTitle(
        state: ParcelVideoPlaybackState,
        fallbackLabel: String,
    ): String {
        state.title.trim().takeIf { it.isNotEmpty() }?.let { return it }
        val url = state.url.trim()
        if (url.isEmpty()) return fallbackLabel
        val host = runCatching { URI(url).host?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
        return host ?: fallbackLabel
    }

    private fun alignEven(value: Int, cap: Int): Int {
        val clamped = value.coerceIn(2, cap)
        return if (clamped and 1 == 1 && clamped > 2) clamped - 1 else clamped
    }

    private val AUDIO_ONLY_EXTENSIONS = listOf(".mp3", ".ogg", ".aac", ".m3u", ".pls", ".flac", ".wav")
    private val VIDEO_EXTENSIONS = listOf(".mp4", ".webm", ".m3u8", ".mov", ".mkv", ".mpd")
}

/**
 * Pure RGBA8 plane unpacker for parcel video frames.
 *
 * Leases full-frame output buffers from [BoundedRgbaBufferPool] and reuses a single [rowScratch]
 * array whenever `rowStride` differs from `width * 4` or `pixelStride > 4`, eliminating per-frame
 * heap allocations once the pool has warmed up. Every returned [ObjectMediaPlayback.MediaFrame]
 * carries an `onRelease` callback that returns its backing array to [pool].
 */
class ParcelVideoRgbaUnpacker(
    private val pool: BoundedRgbaBufferPool = BoundedRgbaBufferPool(),
) {
    private val scratchLock = Any()
    private var rowScratch: ByteArray? = null

    val idleBufferCount: Int
        get() = pool.idleCount

    /**
     * Unpacks a single RGBA8 [ByteBuffer] plane into a pooled [ObjectMediaPlayback.MediaFrame].
     *
     * Returns `null` when dimensions, strides, or buffer bounds are invalid, or when [pool] is
     * closed or cannot allocate.
     */
    fun unpackPlane(
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        buffer: ByteBuffer,
    ): ObjectMediaPlayback.MediaFrame? {
        if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride <= 0) return null
        val neededBytesLong = width.toLong() * height.toLong() * 4L
        if (neededBytesLong <= 0L || neededBytesLong > Int.MAX_VALUE.toLong()) return null
        val neededBytes = neededBytesLong.toInt()
        val lease = pool.acquire(neededBytes) ?: return null
        val rgba = lease.bytes
        val rowBytes = width * 4
        try {
            val limit = buffer.limit()
            if (pixelStride == 4 && rowStride == rowBytes) {
                if (limit < neededBytes) {
                    pool.release(rgba, lease.generation)
                    return null
                }
                buffer.position(0)
                val _ = buffer.get(rgba, 0, neededBytes)
            } else {
                synchronized(scratchLock) {
                    val scratch = rowScratch?.takeIf { it.size >= rowStride } ?: ByteArray(rowStride).also {
                        rowScratch = it
                    }
                    for (row in 0 until height) {
                        val rowStart = row * rowStride
                        if (rowStart >= limit) break
                        val toRead = minOf(rowStride, limit - rowStart)
                        buffer.position(rowStart)
                        val _ = buffer.get(scratch, 0, toRead)
                        val dstOffset = row * rowBytes
                        if (pixelStride == 4) {
                            System.arraycopy(scratch, 0, rgba, dstOffset, minOf(rowBytes, toRead))
                        } else {
                            for (col in 0 until width) {
                                val srcIdx = col * pixelStride
                                val dstIdx = dstOffset + col * 4
                                if (srcIdx + 3 < toRead) {
                                    rgba[dstIdx] = scratch[srcIdx]
                                    rgba[dstIdx + 1] = scratch[srcIdx + 1]
                                    rgba[dstIdx + 2] = scratch[srcIdx + 2]
                                    rgba[dstIdx + 3] = scratch[srcIdx + 3]
                                }
                            }
                        }
                    }
                }
            }
        } catch (err: Throwable) {
            pool.release(rgba, lease.generation)
            throw err
        }
        return ObjectMediaPlayback.MediaFrame(
            textureWidth = width,
            textureHeight = height,
            dirtyX = 0,
            dirtyY = 0,
            dirtyWidth = width,
            dirtyHeight = height,
            rgba = rgba,
            onRelease = { returned -> pool.release(returned, lease.generation) },
        )
    }

    /** Clears all idle pooled buffers and releases the cached scratch row array. */
    fun clearIdleBuffers() {
        pool.clear()
        synchronized(scratchLock) {
            rowScratch = null
        }
    }

    /** Permanently closes the backing buffer pool and drops the scratch row array. */
    fun close() {
        pool.close()
        synchronized(scratchLock) {
            rowScratch = null
        }
    }
}
