package app.linkpoint.viewer.voice

import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.AdHocTranslationOutcome
import app.linkpoint.viewer.data.voiceLiveCaptionsDisplayMode
import app.linkpoint.viewer.data.voiceLiveCaptionsEnabled
import app.linkpoint.viewer.data.voiceLiveCaptionsLayoutMode
import app.linkpoint.viewer.data.voiceLiveCaptionsSpokenLanguageTag
import app.linkpoint.viewer.data.voiceLiveCaptionsTranslationEnabled
import app.linkpoint.viewer.data.voiceLiveCaptionsVerticalOffset
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

fun ViewerHost.createVoiceLiveCaptionController(): VoiceLiveCaptionController = VoiceLiveCaptionController(
    context = app,
    voiceEngine = voiceEngine,
    resolveSpeakerName = { speakerId ->
        if (privacyShieldState.value.isActive || (rlvaEnabled.value && !session.rlva.canShowNames(speakerId))) {
            localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_VOICE_CAPTIONS_SPEAKER_REDACTED))
        } else {
            session.knownName(speakerId)
        }
    },
    localAgentIdProvider = { session.selfId },
    initialEnabled = prefs.voiceLiveCaptionsEnabled,
    maxStoredSegments = prefs.deviceTierDefaults.voiceCaptionMaxStoredSegments,
    ringBufferCapacityBytes = prefs.deviceTierDefaults.voiceCaptionRingBufferBytes,
    initialTranslationEnabled = prefs.voiceLiveCaptionsTranslationEnabled,
    initialSpokenLanguageTag = prefs.voiceLiveCaptionsSpokenLanguageTag,
    initialDisplayMode = prefs.voiceLiveCaptionsDisplayMode,
    initialLayoutMode = prefs.voiceLiveCaptionsLayoutMode,
    initialVerticalOffsetFraction = prefs.voiceLiveCaptionsVerticalOffset,
    translationScope = scope,
    translateAdHoc = { text, allowMeteredDownload ->
        val controller = chatTranslationControllerRef
        if (controller == null) {
            AdHocTranslationOutcome(
                result = TranslationResult.Error(
                    localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED)),
                ),
                isMeteredConnection = networkMonitor.isMetered.value,
                wifiOnlyEnabled = chatTranslationWifiOnly.value,
                isLowStorage = false,
            )
        } else {
            controller.translateAdHoc(
                text = text,
                allowMeteredDownload = allowMeteredDownload,
                sourceLanguageHint = prefs.voiceLiveCaptionsSpokenLanguageTag,
            )
        }
    },
)

fun ViewerHost.setVoiceLiveCaptionsEnabled(enabled: Boolean) {
    prefs.voiceLiveCaptionsEnabled = enabled
    voiceLiveCaptions.setEnabled(enabled)
    syncVoiceLiveCaptionsVisibility(enabled)
}

fun ViewerHost.setVoiceLiveCaptionsTranslationEnabled(enabled: Boolean) {
    prefs.voiceLiveCaptionsTranslationEnabled = enabled
    voiceLiveCaptions.setTranslationEnabled(enabled)
}

fun ViewerHost.setVoiceLiveCaptionsSpokenLanguageTag(languageTag: String?) {
    prefs.voiceLiveCaptionsSpokenLanguageTag = languageTag
    voiceLiveCaptions.setSpokenLanguageTag(languageTag)
}

fun ViewerHost.setVoiceLiveCaptionsDisplayMode(mode: VoiceCaptionDisplayMode) {
    prefs.voiceLiveCaptionsDisplayMode = mode
    voiceLiveCaptions.setDisplayMode(mode)
}

fun ViewerHost.setVoiceLiveCaptionsLayoutMode(mode: VoiceCaptionLayoutMode) {
    prefs.voiceLiveCaptionsLayoutMode = mode
    voiceLiveCaptions.setLayoutMode(mode)
}

fun ViewerHost.setVoiceLiveCaptionsVerticalOffset(fraction: Float) {
    val sanitized = if (fraction.isFinite() && fraction in -1f..1f) fraction else 0f
    prefs.voiceLiveCaptionsVerticalOffset = sanitized
    voiceLiveCaptions.setVerticalOffsetFraction(sanitized)
}
