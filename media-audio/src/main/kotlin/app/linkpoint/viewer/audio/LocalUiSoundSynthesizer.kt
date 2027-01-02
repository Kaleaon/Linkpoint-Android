package app.linkpoint.viewer.audio

import android.media.SoundPool
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.components.UiInteractionSound
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

internal object LocalUiSoundSynthesizer {
    fun notificationChannelFor(effect: UiSoundEffect): BackgroundNotificationChannel? = when (effect) {
        UiSoundEffect.IM_RECEIVED,
        UiSoundEffect.CONFERENCE_CHAT_MESSAGE,
        -> BackgroundNotificationChannel.PRIVATE_IM

        UiSoundEffect.VIP_FRIEND_IM -> BackgroundNotificationChannel.VIP_FRIEND_IM

        UiSoundEffect.GROUP_CHAT_MESSAGE,
        UiSoundEffect.GROUP_NOTICE,
        -> BackgroundNotificationChannel.GROUP_CHAT

        UiSoundEffect.CHAT_MESSAGE -> BackgroundNotificationChannel.LOCAL_CHAT

        UiSoundEffect.OFFER_RECEIVED -> BackgroundNotificationChannel.INVENTORY_OFFERS

        UiSoundEffect.RADAR_ALERT,
        UiSoundEffect.RADAR_WATCHLIST_ALERT,
        -> BackgroundNotificationChannel.RADAR_ALERTS

        UiSoundEffect.ALERT -> BackgroundNotificationChannel.WORLD_ALERTS

        UiSoundEffect.KEYWORD_ALERT -> BackgroundNotificationChannel.KEYWORD_ALERTS

        UiSoundEffect.MONEY_INCREASE -> BackgroundNotificationChannel.LINDEN_SALES

        UiSoundEffect.FRIEND_ONLINE,
        UiSoundEffect.FRIEND_OFFLINE,
        UiSoundEffect.CHAT_TYPING,
        UiSoundEffect.MONEY_DECREASE,
        UiSoundEffect.INVENTORY_UNPACKED,
        UiSoundEffect.TELEPORT,
        UiSoundEffect.SNAPSHOT_SHUTTER,
        UiSoundEffect.HEALTH_REDUCTION,
        -> null
    }

    fun cooldownMsFor(effect: UiSoundEffect): Long = when (effect) {
        UiSoundEffect.CHAT_MESSAGE -> 150L
        UiSoundEffect.CHAT_TYPING -> 300L
        UiSoundEffect.SNAPSHOT_SHUTTER -> 150L
        UiSoundEffect.IM_RECEIVED -> 200L
        UiSoundEffect.VIP_FRIEND_IM -> 200L
        UiSoundEffect.GROUP_CHAT_MESSAGE -> 200L
        UiSoundEffect.CONFERENCE_CHAT_MESSAGE -> 200L
        UiSoundEffect.GROUP_NOTICE -> 200L
        UiSoundEffect.OFFER_RECEIVED -> 200L
        UiSoundEffect.MONEY_INCREASE -> 200L
        UiSoundEffect.MONEY_DECREASE -> 200L
        UiSoundEffect.INVENTORY_UNPACKED -> 250L
        UiSoundEffect.FRIEND_ONLINE -> 250L
        UiSoundEffect.FRIEND_OFFLINE -> 250L
        UiSoundEffect.RADAR_ALERT -> 250L
        UiSoundEffect.RADAR_WATCHLIST_ALERT -> 250L
        UiSoundEffect.ALERT -> 250L
        UiSoundEffect.KEYWORD_ALERT -> 200L
        UiSoundEffect.HEALTH_REDUCTION -> 250L
        UiSoundEffect.TELEPORT -> 300L
    }

    fun durationMsFor(effect: UiSoundEffect): Long = when (effect) {
        UiSoundEffect.IM_RECEIVED -> 290L
        UiSoundEffect.VIP_FRIEND_IM -> 280L
        UiSoundEffect.GROUP_CHAT_MESSAGE -> 220L
        UiSoundEffect.CONFERENCE_CHAT_MESSAGE -> 250L
        UiSoundEffect.CHAT_MESSAGE -> 45L
        UiSoundEffect.CHAT_TYPING -> 35L
        UiSoundEffect.GROUP_NOTICE -> 260L
        UiSoundEffect.OFFER_RECEIVED -> 280L
        UiSoundEffect.MONEY_INCREASE -> 205L
        UiSoundEffect.MONEY_DECREASE -> 205L
        UiSoundEffect.INVENTORY_UNPACKED -> 340L
        UiSoundEffect.TELEPORT -> 420L
        UiSoundEffect.SNAPSHOT_SHUTTER -> 75L
        UiSoundEffect.FRIEND_ONLINE -> 230L
        UiSoundEffect.FRIEND_OFFLINE -> 230L
        UiSoundEffect.RADAR_ALERT -> 160L
        UiSoundEffect.RADAR_WATCHLIST_ALERT -> 260L
        UiSoundEffect.ALERT -> 160L
        UiSoundEffect.KEYWORD_ALERT -> 240L
        UiSoundEffect.HEALTH_REDUCTION -> 180L
    }

    fun synthesize(effect: UiSoundEffect): ShortArray = synthesizeWithGain(effect, LocalUiSounds.UNIT_BASE_GAIN)

    internal fun synthesizeWithGain(effect: UiSoundEffect, gain: Float): ShortArray = when (effect) {
        UiSoundEffect.IM_RECEIVED -> UiSoundWaveforms.twoToneChime(587.33, 880.0, 0.11, 0.18, gain)
        UiSoundEffect.VIP_FRIEND_IM -> UiSoundWaveforms.chordSweep(doubleArrayOf(587.33, 880.0, 1174.66), 0.28, gain)
        UiSoundEffect.GROUP_CHAT_MESSAGE -> UiSoundWaveforms.twoToneChime(493.88, 659.25, 0.09, 0.13, gain * 0.78f)
        UiSoundEffect.CONFERENCE_CHAT_MESSAGE -> UiSoundWaveforms.twoToneChime(523.25, 783.99, 0.10, 0.15, gain * 0.85f)
        UiSoundEffect.CHAT_MESSAGE -> UiSoundWaveforms.singleTone(740.0, 0.045, gain * 0.55f, decay = 48.0)
        UiSoundEffect.CHAT_TYPING -> UiSoundWaveforms.singleTone(620.0, 0.035, gain * 0.42f, decay = 65.0)
        UiSoundEffect.GROUP_NOTICE -> UiSoundWaveforms.twoToneChime(659.25, 987.77, 0.10, 0.16, gain * 0.85f)
        UiSoundEffect.OFFER_RECEIVED -> UiSoundWaveforms.chordSweep(doubleArrayOf(523.25, 659.25, 783.99), 0.28, gain * 0.85f)
        UiSoundEffect.MONEY_INCREASE -> UiSoundWaveforms.twoToneChime(1046.50, 1567.98, 0.065, 0.14, gain * 0.8f)
        UiSoundEffect.MONEY_DECREASE -> UiSoundWaveforms.twoToneChime(987.77, 659.25, 0.065, 0.14, gain * 0.78f)
        UiSoundEffect.INVENTORY_UNPACKED -> UiSoundWaveforms.chordSweep(doubleArrayOf(440.0, 554.37, 659.25, 880.0), 0.34, gain * 0.8f)
        UiSoundEffect.TELEPORT -> UiSoundWaveforms.chordSweep(doubleArrayOf(392.0, 493.88, 587.33, 783.99), 0.42, gain * 0.75f)
        UiSoundEffect.SNAPSHOT_SHUTTER -> UiSoundWaveforms.shutterClick(gain)
        UiSoundEffect.FRIEND_ONLINE -> UiSoundWaveforms.twoToneChime(523.25, 659.25, 0.09, 0.14, gain * 0.8f)
        UiSoundEffect.FRIEND_OFFLINE -> UiSoundWaveforms.twoToneChime(659.25, 440.0, 0.09, 0.14, gain * 0.72f)
        UiSoundEffect.RADAR_ALERT -> UiSoundWaveforms.singleTone(260.0, 0.16, gain * 0.85f, decay = 12.0)
        UiSoundEffect.RADAR_WATCHLIST_ALERT -> UiSoundWaveforms.chordSweep(doubleArrayOf(880.0, 659.25, 1046.50), 0.26, gain * 0.92f)
        UiSoundEffect.ALERT -> UiSoundWaveforms.singleTone(260.0, 0.16, gain * 0.85f, decay = 12.0)
        UiSoundEffect.KEYWORD_ALERT -> UiSoundWaveforms.twoToneChime(880.0, 1318.51, 0.09, 0.15, gain * 0.9f)
        UiSoundEffect.HEALTH_REDUCTION -> UiSoundWaveforms.twoToneChime(330.0, 220.0, 0.08, 0.10, gain * 0.9f)
    }

    fun interactionDurationMsFor(sound: UiInteractionSound): Long = when (sound) {
        UiInteractionSound.BUTTON_TAP -> 24L
        UiInteractionSound.TOGGLE_ON -> 52L
        UiInteractionSound.TOGGLE_OFF -> 50L
        UiInteractionSound.SELECTION_TICK -> 18L
        UiInteractionSound.SLIDER_DETENT -> 14L
        UiInteractionSound.TAB_SWITCH -> 56L
        UiInteractionSound.DRAWER_OPEN -> 72L
        UiInteractionSound.DRAWER_CLOSE -> 64L
        UiInteractionSound.LAYOUT_SWITCH -> 125L
    }

    fun isValidMonoWavFile(file: File): Boolean {
        if (!file.isFile) return false
        val fileLength = file.length()
        if (fileLength <= LocalUiSounds.WAV_HEADER_BYTES) return false
        val header = ByteArray(LocalUiSounds.WAV_HEADER_BYTES)
        val bytesRead = runCatching {
            FileInputStream(file).use { input ->
                var total = 0
                while (total < LocalUiSounds.WAV_HEADER_BYTES) {
                    val read = input.read(header, total, LocalUiSounds.WAV_HEADER_BYTES - total)
                    if (read <= 0) break
                    total += read
                }
                total
            }
        }.getOrDefault(0)
        if (bytesRead != LocalUiSounds.WAV_HEADER_BYTES) return false

        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        if (header[0] != 'R'.code.toByte() || header[1] != 'I'.code.toByte() ||
            header[2] != 'F'.code.toByte() || header[3] != 'F'.code.toByte()
        ) {
            return false
        }
        if (header[8] != 'W'.code.toByte() || header[9] != 'A'.code.toByte() ||
            header[10] != 'V'.code.toByte() || header[11] != 'E'.code.toByte()
        ) {
            return false
        }
        if (header[12] != 'f'.code.toByte() || header[13] != 'm'.code.toByte() ||
            header[14] != 't'.code.toByte() || header[15] != ' '.code.toByte()
        ) {
            return false
        }
        if (header[36] != 'd'.code.toByte() || header[37] != 'a'.code.toByte() ||
            header[38] != 't'.code.toByte() || header[39] != 'a'.code.toByte()
        ) {
            return false
        }
        val subchunk1Size = buf.getInt(16)
        val audioFormat = buf.getShort(20).toInt()
        val channels = buf.getShort(22).toInt()
        val sampleRate = buf.getInt(24)
        val byteRate = buf.getInt(28)
        val blockAlign = buf.getShort(32).toInt()
        val bitsPerSample = buf.getShort(34).toInt()
        val dataSize = buf.getInt(40)
        val chunkSize = buf.getInt(4)
        val expectedBlockAlign = LocalUiSounds.CHANNELS * (LocalUiSounds.BITS_PER_SAMPLE / 8)
        val expectedByteRate = LocalUiSounds.SAMPLE_RATE * expectedBlockAlign
        return subchunk1Size == 16 &&
            audioFormat == 1 &&
            channels == LocalUiSounds.CHANNELS &&
            sampleRate == LocalUiSounds.SAMPLE_RATE &&
            byteRate == expectedByteRate &&
            blockAlign == expectedBlockAlign &&
            bitsPerSample == LocalUiSounds.BITS_PER_SAMPLE &&
            dataSize > 0 &&
            chunkSize == 36 + dataSize &&
            fileLength == LocalUiSounds.WAV_HEADER_BYTES.toLong() + dataSize.toLong()
    }

    fun encodeMonoWav(pcm: ShortArray): ByteArray {
        val dataSize = pcm.size * 2
        val totalChunkSize = 36 + dataSize
        val byteRate = LocalUiSounds.SAMPLE_RATE * LocalUiSounds.CHANNELS * (LocalUiSounds.BITS_PER_SAMPLE / 8)
        val blockAlign = LocalUiSounds.CHANNELS * (LocalUiSounds.BITS_PER_SAMPLE / 8)
        val out = ByteArray(LocalUiSounds.WAV_HEADER_BYTES + dataSize)

        // RIFF header
        out[0] = 'R'.code.toByte()
        out[1] = 'I'.code.toByte()
        out[2] = 'F'.code.toByte()
        out[3] = 'F'.code.toByte()
        writeIntLe(out, 4, totalChunkSize)
        out[8] = 'W'.code.toByte()
        out[9] = 'A'.code.toByte()
        out[10] = 'V'.code.toByte()
        out[11] = 'E'.code.toByte()

        // fmt sub-chunk
        out[12] = 'f'.code.toByte()
        out[13] = 'm'.code.toByte()
        out[14] = 't'.code.toByte()
        out[15] = ' '.code.toByte()
        writeIntLe(out, 16, 16)
        writeShortLe(out, 20, 1) // PCM
        writeShortLe(out, 22, LocalUiSounds.CHANNELS)
        writeIntLe(out, 24, LocalUiSounds.SAMPLE_RATE)
        writeIntLe(out, 28, byteRate)
        writeShortLe(out, 32, blockAlign)
        writeShortLe(out, 34, LocalUiSounds.BITS_PER_SAMPLE)

        // data sub-chunk
        out[36] = 'd'.code.toByte()
        out[37] = 'a'.code.toByte()
        out[38] = 't'.code.toByte()
        out[39] = 'a'.code.toByte()
        writeIntLe(out, 40, dataSize)

        var offset = LocalUiSounds.WAV_HEADER_BYTES
        for (sample in pcm) {
            val s = sample.toInt()
            out[offset++] = (s and 0xFF).toByte()
            out[offset++] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun writeIntLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    /**
     * Pure, deterministic procedural synthesizer for pack-aware UI interaction cues.
     * Output is normalized mono 16-bit PCM scaled dynamically by [SoundPool.play].
     */
    internal fun synthesizeInteractionPcm(
        sound: UiInteractionSound,
        profile: UiAudioProfile,
    ): ShortArray = when (sound) {
        UiInteractionSound.BUTTON_TAP -> synthesizeStepCue(
            profile = profile,
            baseFreqHz = profileBaseFreq(profile, 660.0),
            endFreqHz = profileBaseFreq(profile, 610.0),
            durSec = 0.024,
            gain = 0.30f,
            decay = 95.0,
        )

        UiInteractionSound.TOGGLE_ON -> synthesizeDualCue(
            profile = profile,
            f1 = profileBaseFreq(profile, 520.0),
            f2 = profileBaseFreq(profile, 780.0),
            d1 = 0.020,
            d2 = 0.032,
            gain = 0.32f,
        )

        UiInteractionSound.TOGGLE_OFF -> synthesizeDualCue(
            profile = profile,
            f1 = profileBaseFreq(profile, 720.0),
            f2 = profileBaseFreq(profile, 460.0),
            d1 = 0.020,
            d2 = 0.030,
            gain = 0.28f,
        )

        UiInteractionSound.SELECTION_TICK -> synthesizeStepCue(
            profile = profile,
            baseFreqHz = profileBaseFreq(profile, 920.0),
            endFreqHz = profileBaseFreq(profile, 980.0),
            durSec = 0.018,
            gain = 0.24f,
            decay = 130.0,
        )

        UiInteractionSound.SLIDER_DETENT -> synthesizeStepCue(
            profile = profile,
            baseFreqHz = profileBaseFreq(profile, 1080.0),
            endFreqHz = profileBaseFreq(profile, 1020.0),
            durSec = 0.014,
            gain = 0.18f,
            decay = 170.0,
        )

        UiInteractionSound.TAB_SWITCH -> synthesizeDualCue(
            profile = profile,
            f1 = profileBaseFreq(profile, 587.33),
            f2 = profileBaseFreq(profile, 740.0),
            d1 = 0.022,
            d2 = 0.034,
            gain = 0.30f,
        )

        UiInteractionSound.DRAWER_OPEN -> synthesizeStepCue(
            profile = profile,
            baseFreqHz = profileBaseFreq(profile, 440.0),
            endFreqHz = profileBaseFreq(profile, 680.0),
            durSec = 0.072,
            gain = 0.32f,
            decay = 36.0,
        )

        UiInteractionSound.DRAWER_CLOSE -> synthesizeStepCue(
            profile = profile,
            baseFreqHz = profileBaseFreq(profile, 640.0),
            endFreqHz = profileBaseFreq(profile, 390.0),
            durSec = 0.064,
            gain = 0.28f,
            decay = 42.0,
        )

        UiInteractionSound.LAYOUT_SWITCH -> synthesizePackSignature(profile)
    }

    private fun profileBaseFreq(profile: UiAudioProfile, neutralHz: Double): Double = when (profile) {
        UiAudioProfile.RETRO_CONSOLE -> neutralHz * 0.86
        UiAudioProfile.TACTICAL_SCIFI -> neutralHz * 1.18
        UiAudioProfile.GLASS_AND_AQUA -> neutralHz * 1.28
        UiAudioProfile.MINIMAL_EDITORIAL -> neutralHz * 0.78
        UiAudioProfile.NEUTRAL -> neutralHz
    }

    private fun sampleOscillator(profile: UiAudioProfile, phaseRad: Double): Double = when (profile) {
        // Band-limited pulse/square feel for CRT & classic desktop consoles.
        UiAudioProfile.RETRO_CONSOLE -> {
            sin(phaseRad) * 0.70 + sin(3.0 * phaseRad) * 0.22 + sin(5.0 * phaseRad) * 0.08
        }

        // Crisp telemetry sine + bright second harmonic for LCARS / Stargate / HUDs.
        UiAudioProfile.TACTICAL_SCIFI -> {
            sin(phaseRad) * 0.76 + sin(2.0 * phaseRad) * 0.18 + sin(3.0 * phaseRad) * 0.06
        }

        // Crystalline bell-like shimmer for Liquid Glass / Aqua / Aero.
        UiAudioProfile.GLASS_AND_AQUA -> {
            sin(phaseRad) * 0.68 + sin(2.0 * phaseRad) * 0.20 + sin(2.76 * phaseRad) * 0.12
        }

        // Warm damped percussive fundamental for Swiss Grid / Press / Editorial.
        UiAudioProfile.MINIMAL_EDITORIAL -> {
            sin(phaseRad) * 0.88 + sin(1.5 * phaseRad) * 0.12
        }

        // Clean neutral reference sine.
        UiAudioProfile.NEUTRAL -> sin(phaseRad)
    }

    private fun synthesizeStepCue(
        profile: UiAudioProfile,
        baseFreqHz: Double,
        endFreqHz: Double,
        durSec: Double,
        gain: Float,
        decay: Double,
    ): ShortArray {
        val frames = (LocalUiSounds.SAMPLE_RATE * durSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames)
        var phase = 0.0
        for (i in 0 until frames) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val progress = i.toDouble() / frames
            val freq = baseFreqHz + (endFreqHz - baseFreqHz) * progress
            phase += 2.0 * PI * freq / LocalUiSounds.SAMPLE_RATE
            val attack = minOf(1.0, t / 0.002)
            val release = minOf(1.0, (durSec - t) / 0.004).coerceAtLeast(0.0)
            val env = exp(-decay * t) * attack * release
            val sample = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
            out[i] = sample
        }
        return out
    }

    private fun synthesizeDualCue(
        profile: UiAudioProfile,
        f1: Double,
        f2: Double,
        d1: Double,
        d2: Double,
        gain: Float,
    ): ShortArray {
        val n1 = (LocalUiSounds.SAMPLE_RATE * d1).toInt().coerceAtLeast(1)
        val n2 = (LocalUiSounds.SAMPLE_RATE * d2).toInt().coerceAtLeast(1)
        val out = ShortArray(n1 + n2)
        var phase = 0.0
        for (i in 0 until n1) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            phase += 2.0 * PI * f1 / LocalUiSounds.SAMPLE_RATE
            val env = exp(-55.0 * t) * minOf(1.0, t / 0.002)
            val s = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
            out[i] = s
        }
        phase = 0.0
        for (i in 0 until n2) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            phase += 2.0 * PI * f2 / LocalUiSounds.SAMPLE_RATE
            val env = exp(-48.0 * t) * minOf(1.0, t / 0.002)
            val s = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
            out[n1 + i] = s
        }
        return out
    }

    private fun synthesizePackSignature(profile: UiAudioProfile): ShortArray {
        val notes = when (profile) {
            UiAudioProfile.RETRO_CONSOLE -> doubleArrayOf(392.0, 523.25, 659.25)
            UiAudioProfile.TACTICAL_SCIFI -> doubleArrayOf(587.33, 880.0, 1174.66)
            UiAudioProfile.GLASS_AND_AQUA -> doubleArrayOf(523.25, 659.25, 987.77)
            UiAudioProfile.MINIMAL_EDITORIAL -> doubleArrayOf(330.0, 440.0, 523.25)
            UiAudioProfile.NEUTRAL -> doubleArrayOf(440.0, 554.37, 659.25)
        }
        val durSec = 0.125
        val frames = (LocalUiSounds.SAMPLE_RATE * durSec).toInt()
        val out = ShortArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / LocalUiSounds.SAMPLE_RATE
            val masterEnv = exp(-12.0 * t) * minOf(1.0, t / 0.004)
            var sum = 0.0
            for (k in notes.indices) {
                val onset = k * 0.026
                if (t >= onset) {
                    val lt = t - onset
                    val noteEnv = exp(-24.0 * lt) * minOf(1.0, lt / 0.003)
                    sum += sampleOscillator(profile, 2.0 * PI * notes[k] * lt) * noteEnv
                }
            }
            val s = ((sum / notes.size) * masterEnv * 0.36f * 32767.0)
                .toInt()
                .coerceIn(-32767, 32767)
                .toShort()
            out[i] = s
        }
        return out
    }
}
