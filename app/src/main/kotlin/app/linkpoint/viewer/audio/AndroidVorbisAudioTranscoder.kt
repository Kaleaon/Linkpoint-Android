package app.linkpoint.viewer.audio

import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.audio.WavPcmParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android `:app` implementation of [AudioUploadTranscoder].
 *
 * Parses and normalizes RIFF WAVE (`.wav`) PCM inputs to 44.1 kHz mono 16-bit PCM via
 * [WavPcmParser] (enforcing Second Life's 30-second sound limit) and encodes them into an
 * RFC 3533 Ogg Vorbis (`OggS`) stream via the bundled native `libogg` + `libvorbisenc` JNI
 * encoder ([NativeVorbisEncoder]). Existing Ogg Vorbis (`.ogg`) files are passed through directly.
 */
class AndroidVorbisAudioTranscoder internal constructor(
    private val encodePcm: (ShortArray, Int) -> NativeVorbisEncoder.EncodeResult,
) : AudioUploadTranscoder {

    constructor() : this(
        encodePcm = { pcm, sampleRateHz ->
            NativeVorbisEncoder.encodePcm16Mono(
                pcm16Mono = pcm,
                sampleRateHz = sampleRateHz,
                quality = NativeVorbisEncoder.DEFAULT_QUALITY,
            )
        },
    )

    override suspend fun transcodeToVorbis(
        rawBytes: ByteArray,
        fileName: String,
    ): TranscodedAudioResult = withContext(Dispatchers.Default) {
        if (WavPcmParser.isOggContainer(rawBytes)) {
            return@withContext TranscodedAudioResult(
                oggVorbisBytes = rawBytes,
                durationSec = 0f,
                sampleRateHz = WavPcmParser.SL_SAMPLE_RATE_HZ,
                channels = 1,
                wasAlreadyOgg = true,
            )
        }

        val wav = WavPcmParser.parseAndNormalizeForSecondLife(rawBytes)
        val oggBytes = when (val result = encodePcm(wav.pcm16Mono44100, WavPcmParser.SL_SAMPLE_RATE_HZ)) {
            is NativeVorbisEncoder.EncodeResult.Success -> result.oggVorbisBytes
            is NativeVorbisEncoder.EncodeResult.Error -> error(result.message)
        }
        TranscodedAudioResult(
            oggVorbisBytes = oggBytes,
            durationSec = wav.durationSec,
            sampleRateHz = WavPcmParser.SL_SAMPLE_RATE_HZ,
            channels = 1,
            wasAlreadyOgg = false,
        )
    }
}
