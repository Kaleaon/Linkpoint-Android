package app.linkpoint.viewer.ui


sealed class SlashCommandDispatchResult {
    abstract val clearInput: Boolean

    data object Ignored : SlashCommandDispatchResult() {
        override val clearInput: Boolean = false
    }

    data object ChatSent : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Status(val message: String) : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Error(
        val message: String,
        override val clearInput: Boolean = false,
    ) : SlashCommandDispatchResult()
}
