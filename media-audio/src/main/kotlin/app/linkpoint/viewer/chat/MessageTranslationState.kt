package app.linkpoint.viewer.chat

import app.linkpoint.core.chat.TranslationResult

/**
 * UI-observable inline translation state for an individual chat message row.
 */
sealed class MessageTranslationState {
    data object Loading : MessageTranslationState()

    data class Translated(
        val translatedText: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val showingOriginal: Boolean = false,
    ) : MessageTranslationState()

    data class Error(
        val message: String,
    ) : MessageTranslationState()
}

/**
 * Outcome returned by ad-hoc translation requests (such as Visual Lens OCR or live voice
 * captions), pairing the raw [TranslationResult] with the governance and network metadata
 * needed to surface a model download prompt when a pack is missing.
 */
data class AdHocTranslationOutcome(
    val result: TranslationResult,
    val isMeteredConnection: Boolean,
    val wifiOnlyEnabled: Boolean,
    val isLowStorage: Boolean,
)

/** Canonical conversation IDs shared by chat translation and commute spoken readout. */
object ChatTranslationConversationIds {
    const val LOCAL_CONVERSATION_ID: String = "local"

    fun imConversationId(peerId: String): String = "im:$peerId"

    fun groupConversationId(groupId: String): String = "group:$groupId"
}
