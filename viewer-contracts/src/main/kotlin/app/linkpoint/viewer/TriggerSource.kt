package app.linkpoint.viewer

/** Typed origin of a Quick Routine trigger (`linkpoint://routine/<id>`). */
sealed interface TriggerSource {
    data object Uri : TriggerSource

    data object Nfc : TriggerSource

    data object VoiceAssistant : TriggerSource

    data class Qr(
        val title: String? = null,
    ) : TriggerSource

    data class Custom(
        val label: String,
    ) : TriggerSource
}
