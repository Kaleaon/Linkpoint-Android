package app.linkpoint.core.voice

/**
 * The platform-neutral voice APM plan (design §14 U-32, session 272):
 * what an engine feeds its libwebrtc `webrtc::AudioProcessing::Config`,
 * derived purely from [VoiceProcessingSettings] (U-62) by the viewer
 * mapping.
 *
 * The mapping is the official viewer's `setAudioConfig`
 * (`indra/llwebrtc/llwebrtc.cpp`, pinned from `llwebrtc.cpp:579-612`
 * @ cf586871 and re-captured @ `a0d172be4421666b61356b1694b04ea036d59f91`,
 * Dec 1, 2026 — session 272 spec-capture):
 * - `mEchoCancellation` → `echo_canceller.enabled`
 *   (`mobile_mode` stays false — the viewer never enables it).
 * - `mAGC` → `gain_controller2.enabled`; `gain_controller1` is
 *   ALWAYS false (AGC2 replaces AGC1) and `adaptive_digital` is
 *   ALWAYS true when AGC2 is on.
 * - `mNoiseSuppressionLevel` NONE / LOW / MODERATE / HIGH / VERY_HIGH:
 *   NONE disables `noise_suppression` (no level applies);
 *   1..4 → kLow / kModerate / kHigh / kVeryHigh.
 * - `high_pass_filter` and `transient_suppression` are ALWAYS true.
 * - The pipeline is ALWAYS multi-channel render + capture, and the
 *   ProcessingConfig is ALWAYS 48,000 Hz, 2 channels (input / output /
 *   reverse) — the 48 kHz stereo Opus path.
 *
 * No DSP lives here and no `org.webrtc` type is referenced: the Java
 * SDK has NO `AudioProcessingConfig` class (verified absent from
 * WebRTC main, session 272 — do not spec it), so each engine applies
 * this plan through its own factory (Android: a custom
 * `AudioProcessingFactory` feeding the native Config; Windows:
 * `dev.onvoid.webrtc`'s equivalent). The plan is the shared contract
 * so every platform's engine applies the same viewer-faithful values.
 *
 * The viewer also disables built-in (hardware) NS/AGC/AEC entirely and
 * runs software APM only, with a custom capture post-processor — the
 * trunk follows that line (see the U-32 design entry); this plan
 * carries the software-APM values only.
 */
data class VoiceApmConfig(
    /** `echo_canceller.enabled` — the viewer's `VoiceEchoCancellation`. */
    val echoCancellerEnabled: Boolean,
    /** `echo_canceller.mobile_mode` — always false (the viewer never enables it). */
    val echoCancellerMobileMode: Boolean,
    /** `gain_controller1.enabled` — always false (AGC2 replaces AGC1). */
    val gainController1Enabled: Boolean,
    /** `gain_controller2.enabled` — the viewer's `VoiceAutomaticGainControl`. */
    val gainController2Enabled: Boolean,
    /** `gain_controller2.adaptive_digital.enabled` — always true. */
    val gainController2AdaptiveDigital: Boolean,
    /** `high_pass_filter.enabled` — always true. */
    val highPassFilterEnabled: Boolean,
    /** `transient_suppression.enabled` — always true. */
    val transientSuppressionEnabled: Boolean,
    /** `noise_suppression.enabled` — false only at level None (0). */
    val noiseSuppressionEnabled: Boolean,
    /**
     * `noise_suppression.level` — kLow / kModerate / kHigh / kVeryHigh
     * for levels 1..4; null at None (0), where no level applies because
     * the component is disabled.
     */
    val noiseSuppressionLevel: NoiseSuppressionLevel?,
    /** `pipeline.multi_channel_render` — always true. */
    val pipelineMultiChannelRender: Boolean,
    /** `pipeline.multi_channel_capture` — always true. */
    val pipelineMultiChannelCapture: Boolean,
    /** ProcessingConfig sample rate — always 48,000 Hz. */
    val sampleRateHz: Int,
    /** ProcessingConfig channels — always 2 (stereo). */
    val channels: Int,
) {
    /** `webrtc::AudioProcessing::Config::NoiseSuppression::Level`. */
    enum class NoiseSuppressionLevel { LOW, MODERATE, HIGH, VERY_HIGH }

    companion object {
        /** The viewer's ProcessingConfig: 48,000 Hz, 2 channels. */
        const val SAMPLE_RATE_HZ: Int = 48000
        /** The viewer's ProcessingConfig channel count. */
        const val CHANNELS: Int = 2

        /**
         * Builds the APM plan from the U-62 settings by the viewer
         * mapping above. Out-of-range noise levels cannot arrive here
         * ([VoiceProcessingSettings.parse] clamps on parse and the
         * constructor default is in range); a defensive coerce keeps
         * the resolver total anyway.
         */
        fun fromSettings(settings: VoiceProcessingSettings): VoiceApmConfig {
            val level = settings.noiseSuppressionLevel.coerceIn(
                VoiceProcessingSettings.NS_NONE, VoiceProcessingSettings.NS_VERY_HIGH)
            return VoiceApmConfig(
                echoCancellerEnabled = settings.echoCancellation,
                echoCancellerMobileMode = false,
                gainController1Enabled = false,
                gainController2Enabled = settings.automaticGainControl,
                gainController2AdaptiveDigital = true,
                highPassFilterEnabled = true,
                transientSuppressionEnabled = true,
                noiseSuppressionEnabled = level != VoiceProcessingSettings.NS_NONE,
                noiseSuppressionLevel = when (level) {
                    VoiceProcessingSettings.NS_LOW -> NoiseSuppressionLevel.LOW
                    VoiceProcessingSettings.NS_MODERATE -> NoiseSuppressionLevel.MODERATE
                    VoiceProcessingSettings.NS_HIGH -> NoiseSuppressionLevel.HIGH
                    VoiceProcessingSettings.NS_VERY_HIGH -> NoiseSuppressionLevel.VERY_HIGH
                    else -> null
                },
                pipelineMultiChannelRender = true,
                pipelineMultiChannelCapture = true,
                sampleRateHz = SAMPLE_RATE_HZ,
                channels = CHANNELS,
            )
        }
    }
}
