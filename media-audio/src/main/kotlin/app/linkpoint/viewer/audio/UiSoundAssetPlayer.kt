package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Validation outcome for a user-supplied Second Life UI sound UUID string. */
sealed interface UiSoundUuidValidationResult {
    data object Empty : UiSoundUuidValidationResult
    data class Valid(val uuid: UUID) : UiSoundUuidValidationResult
    data object InvalidFormat : UiSoundUuidValidationResult
    data object SentinelUuid : UiSoundUuidValidationResult
}

/**
 * Pure-Kotlin UUID validator shared by [AudioSettings], [LocalUiSounds], and the Sound UI Sounds
 * editor so malformed or sentinel texture/null UUIDs are rejected before touching [SoundFetcher].
 */
object UiSoundUuidValidator {
    private val CANONICAL_UUID_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    /** Mirrors [SoundFetcher]'s sentinel check: null, blank, invisible, default-avatar, and BoM IDs. */
    fun isSentinelUuid(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
        id == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(id)

    fun isValidSoundUuid(id: UUID): Boolean = !isSentinelUuid(id)

    fun validateInput(raw: String): UiSoundUuidValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return UiSoundUuidValidationResult.Empty
        if (!CANONICAL_UUID_REGEX.matches(trimmed)) return UiSoundUuidValidationResult.InvalidFormat
        val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull()
            ?: return UiSoundUuidValidationResult.InvalidFormat
        return if (isSentinelUuid(parsed)) {
            UiSoundUuidValidationResult.SentinelUuid
        } else {
            UiSoundUuidValidationResult.Valid(parsed)
        }
    }

    fun parseValidUuidOrNull(raw: String?): UUID? {
        if (raw.isNullOrBlank()) return null
        return when (val result = validateInput(raw)) {
            is UiSoundUuidValidationResult.Valid -> result.uuid
            else -> null
        }
    }
}

/**
 * Local-only player for custom Second Life Ogg Vorbis UI sound assets.
 *
 * Reuses [InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge] (non-spatial stereo PCM
 * decoded via [OggVorbisPcmDecoder]) and [SoundFetcher] (which preserves opaque `ViewerAsset`
 * capability URLs verbatim, including HTTP URLs on custom/OpenSim grids, and never emits simulator
 * sound trigger packets).
 */
interface UiSoundAssetPlayer {
    /** Preloads valid non-sentinel sound UUIDs into disk/memory cache without blocking the caller. */
    fun preload(soundIds: Collection<UUID>)

    /** Returns true when [soundId] is already decoded/cached in memory or staged on disk. */
    fun isAssetReady(soundId: UUID): Boolean

    /**
     * Attempts to play cached/staged [soundId] locally at [volume].
     *
     * Returns `true` when playback was dispatched to the non-spatial stereo PCM bridge; invokes
     * [onCompleted] on normal completion or [onFailed] if asynchronous decode/playback fails so
     * [LocalUiSounds] can fall back to the Android notification tone or procedural chime.
     */
    fun play(
        soundId: UUID,
        volume: Float,
        onCompleted: () -> Unit,
        onFailed: () -> Unit,
    ): Boolean

    /** Stops any active custom SL UI sound playback immediately. Idempotent. */
    fun stop()
}

internal fun UiSoundAssetPlayer.tryPlayWithFocus(
    soundId: UUID,
    effect: UiSoundEffect,
    volume: Float,
    userInitiated: Boolean,
    bypassDnd: Boolean,
    policyCoordinator: UiAudioPolicyCoordinator?,
    onFallback: () -> Unit,
    onDeniedOrNotStarted: () -> Unit,
): Boolean {
    if (!isAssetReady(soundId)) {
        preload(listOf(soundId))
        onDeniedOrNotStarted()
        return false
    }
    val lease = policyCoordinator?.let {
        it.acquireFocusLease(effect, volume, userInitiated, bypassDnd = bypassDnd) ?: run {
            onDeniedOrNotStarted()
            return false
        }
    }
    val started = play(
        soundId = soundId,
        volume = volume,
        onCompleted = { lease?.let { policyCoordinator.releaseFocusLease(it) } },
        onFailed = {
            lease?.let { policyCoordinator.releaseFocusLease(it) }
            onFallback()
        },
    )
    if (!started) {
        lease?.let { policyCoordinator.releaseFocusLease(it) }
        onDeniedOrNotStarted()
    }
    return started
}

/**
 * Default Android implementation of [UiSoundAssetPlayer] backed by [SoundFetcher] and
 * [InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge].
 */
internal class AndroidUiSoundAssetPlayer(
    private val sounds: SoundFetcher?,
    private val stagedFileProvider: (UUID) -> File?,
    private val bridge: InventorySoundPreviewController.SoundPreviewPlayerBridge,
) : UiSoundAssetPlayer {
    constructor(
        scope: CoroutineScope,
        sounds: SoundFetcher,
        stagedDirProvider: () -> File,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        sounds = sounds,
        stagedFileProvider = { id ->
            File(stagedDirProvider(), "$id.ogg").takeIf { it.isFile && it.length() > 0L }
        },
        bridge = InventorySoundPreviewController.AndroidSoundPreviewPlayerBridge(
            scope = scope,
            sounds = sounds,
            stagedFileProvider = { id ->
                File(stagedDirProvider(), "$id.ogg").takeIf { it.isFile && it.length() > 0L }
            },
            ioDispatcher = ioDispatcher,
        ),
    )

    private val lock = Any()
    private val tokenSeq = AtomicLong(0L)
    private var activeToken: Long? = null

    override fun preload(soundIds: Collection<UUID>) {
        val fetcher = sounds ?: return
        for (id in soundIds) {
            if (UiSoundUuidValidator.isValidSoundUuid(id)) {
                fetcher.request(id)
            }
        }
    }

    override fun isAssetReady(soundId: UUID): Boolean {
        if (!UiSoundUuidValidator.isValidSoundUuid(soundId)) return false
        if (sounds?.isReady(soundId) == true) return true
        val staged = stagedFileProvider(soundId)
        return staged != null && staged.isFile && staged.length() > 0L
    }

    override fun play(
        soundId: UUID,
        volume: Float,
        onCompleted: () -> Unit,
        onFailed: () -> Unit,
    ): Boolean {
        if (!UiSoundUuidValidator.isValidSoundUuid(soundId)) return false
        if (!isAssetReady(soundId)) {
            sounds?.request(soundId)
            return false
        }

        val token = tokenSeq.incrementAndGet()
        val previousToken = synchronized(lock) {
            val prev = activeToken
            activeToken = token
            prev
        }
        if (previousToken != null) {
            val _ = runCatching { bridge.stop(previousToken) }
        }

        val finished = AtomicBoolean(false)
        val started = runCatching {
            bridge.play(
                token = token,
                soundId = soundId,
                volume = volume.coerceIn(0f, 1f),
                onCompleted = {
                    if (finished.compareAndSet(false, true)) {
                        clearTokenIfActive(token)
                        onCompleted()
                    }
                },
                onFailed = {
                    if (finished.compareAndSet(false, true)) {
                        clearTokenIfActive(token)
                        onFailed()
                    }
                },
            )
        }.getOrDefault(false)

        if (!started) {
            clearTokenIfActive(token)
            return false
        }
        return true
    }

    override fun stop() {
        val tokenToStop = synchronized(lock) {
            val current = activeToken
            activeToken = null
            current
        }
        if (tokenToStop != null) {
            val _ = runCatching { bridge.stop(tokenToStop) }
        }
    }

    private fun clearTokenIfActive(token: Long) {
        synchronized(lock) {
            if (activeToken == token) {
                activeToken = null
            }
        }
    }
}

internal object UiSoundWaveforms {
    fun singleTone(freqHz: Double, durSec: Double, gain: Float, decay: Double = 22.0): ShortArray {
        val frames = (LocalUiSounds.SAMPLE_RATE * durSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val env = kotlin.math.exp(-decay * t) * minOf(1.0, t / 0.004)
            out[i] = (kotlin.math.sin(2.0 * kotlin.math.PI * freqHz * t) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
        }
        return out
    }

    fun twoToneChime(f1: Double, f2: Double, d1: Double, d2: Double, gain: Float): ShortArray {
        val n1 = (LocalUiSounds.SAMPLE_RATE * d1).toInt()
        val n2 = (LocalUiSounds.SAMPLE_RATE * d2).toInt()
        val out = ShortArray(n1 + n2)
        for (i in 0 until n1) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val env = kotlin.math.exp(-14.0 * t) * minOf(1.0, t / 0.005)
            out[i] = (kotlin.math.sin(2.0 * kotlin.math.PI * f1 * t) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
        }
        for (i in 0 until n2) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val env = kotlin.math.exp(-12.0 * t) * minOf(1.0, t / 0.005)
            out[n1 + i] = (kotlin.math.sin(2.0 * kotlin.math.PI * f2 * t) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
        }
        return out
    }

    fun chordSweep(freqs: DoubleArray, durSec: Double, gain: Float): ShortArray {
        val frames = (LocalUiSounds.SAMPLE_RATE * durSec).toInt()
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val env = kotlin.math.exp(-4.8 * t) * minOf(1.0, t / 0.015)
            var sum = 0.0
            for (k in freqs.indices) {
                val onset = k * 0.035
                if (t >= onset) {
                    val lt = t - onset
                    sum += kotlin.math.sin(2.0 * kotlin.math.PI * freqs[k] * lt) * kotlin.math.exp(-4.0 * lt)
                }
            }
            out[i] = ((sum / freqs.size) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    fun shutterClick(gain: Float): ShortArray {
        val frames = (LocalUiSounds.SAMPLE_RATE * 0.075).toInt()
        val out = ShortArray(frames)
        var rng = 0x5A17C311
        for (i in 0 until frames) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            rng = rng * 1664525 + 1013904223
            val noise = ((rng ushr 16) and 0xFFFF) / 32768.0 - 1.0
            val click1 = kotlin.math.exp(-180.0 * t)
            val click2 = if (t > 0.032) kotlin.math.exp(-160.0 * (t - 0.032)) else 0.0
            out[i] = (noise * (click1 + click2 * 0.8) * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }
}
